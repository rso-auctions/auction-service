package si.fri.rso.auctions.auction.service.impl;

import io.quarkus.narayana.jta.QuarkusTransaction;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;
import si.fri.rso.auctions.auction.clients.catalog.CatalogClient;
import si.fri.rso.auctions.auction.clients.catalog.CatalogItem;
import si.fri.rso.auctions.auction.clients.catalog.CatalogItemStatus;
import si.fri.rso.auctions.auction.events.AuctionScheduled;
import si.fri.rso.auctions.auction.exceptions.InvalidAuctionException;
import si.fri.rso.auctions.auction.exceptions.ItemAlreadyInAuctionException;
import si.fri.rso.auctions.auction.exceptions.ItemNotApprovedException;
import si.fri.rso.auctions.auction.exceptions.NotItemOwnerException;
import si.fri.rso.auctions.auction.exceptions.SchedulingDisabledException;
import si.fri.rso.auctions.auction.lib.dto.AuctionCreateRequest;
import si.fri.rso.auctions.auction.lib.dto.AuctionSummary;
import si.fri.rso.auctions.auction.mappers.AuctionSummaryMapper;
import si.fri.rso.auctions.auction.persistence.AuctionEventRepository;
import si.fri.rso.auctions.auction.persistence.AuctionSummaryRepository;
import si.fri.rso.auctions.auction.persistence.Constraints;
import si.fri.rso.auctions.auction.persistence.OpenAuctionRepository;
import si.fri.rso.auctions.auction.persistence.models.AuctionSummaryEntity;
import si.fri.rso.auctions.auction.persistence.models.OpenAuctionEntity;
import si.fri.rso.auctions.auction.projections.AuctionProjection;
import si.fri.rso.auctions.auction.rules.AuctionRules;
import si.fri.rso.auctions.auction.rules.RulesRegistry;
import si.fri.rso.auctions.auction.security.CurrentUser;
import si.fri.rso.auctions.auction.service.AuctionCommandService;
import si.fri.rso.auctions.auction.tenancy.TenantContext;

/**
 * Default implementation of {@link AuctionCommandService}.
 *
 * <p>Scheduling asks catalog-service first and writes afterwards, in a transaction of its own: the gRPC call, with
 * its retries, never holds a database connection. Nothing is reserved in the catalog. The rule "one open auction per
 * item" is kept here, by the primary key of open_auctions, and catalog-service learns of the auction from its
 * AuctionScheduled event, relayed to NATS.
 *
 * <p>The new event, the open-auction row and the read model's row (AuctionProjection) are written in one transaction,
 * so they never disagree.
 */
@ApplicationScoped
public class AuctionCommandServiceImpl implements AuctionCommandService {

  private static final Logger LOG = Logger.getLogger(AuctionCommandServiceImpl.class);
  /** A start a little in the past (clock differences, a slow request) counts as now. */
  private static final Duration START_TOLERANCE = Duration.ofMinutes(5);
  /** Slack on the shortest duration, for an end the client computed as "now + 1 h" before the request travelled. */
  private static final Duration DURATION_SLACK = Duration.ofMinutes(1);
  private final CatalogClient catalogClient;
  private final CurrentUser currentUser;
  private final TenantContext tenantContext;
  private final AuctionEventRepository eventRepository;
  private final OpenAuctionRepository openAuctionRepository;
  private final AuctionSummaryRepository summaryRepository;
  private final AuctionSummaryMapper summaryMapper;
  private final AuctionProjection projection;
  private final RulesRegistry rulesRegistry;
  private final String currency;

  public AuctionCommandServiceImpl(
      CatalogClient catalogClient,
      CurrentUser currentUser,
      TenantContext tenantContext,
      AuctionEventRepository eventRepository,
      OpenAuctionRepository openAuctionRepository,
      AuctionSummaryRepository summaryRepository,
      AuctionSummaryMapper summaryMapper,
      AuctionProjection projection,
      RulesRegistry rulesRegistry,
      @ConfigProperty(name = "rso.auctions.currency") String currency) {
    this.catalogClient = catalogClient;
    this.currentUser = currentUser;
    this.tenantContext = tenantContext;
    this.eventRepository = eventRepository;
    this.openAuctionRepository = openAuctionRepository;
    this.summaryRepository = summaryRepository;
    this.summaryMapper = summaryMapper;
    this.projection = projection;
    this.rulesRegistry = rulesRegistry;
    this.currency = currency;
  }

  @Override
  public AuctionSummary schedule(AuctionCreateRequest request) {
    String sellerId = currentUser.requireId();
    String tenantId = tenantContext.getTenantId().orElseThrow();
    // The tenant's rules as they are now (they can change while the service runs, RulesRegistry); checked before
    // the remote call, so a request that cannot succeed does not reach catalog-service.
    AuctionRules rules = rulesRegistry.forTenant(tenantId);
    if (!rules.schedulingEnabled()) {
      throw new SchedulingDisabledException();
    }
    Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    Instant startsAt = startOf(request, now);
    Instant endsAt = request.endsAt().truncatedTo(ChronoUnit.MILLIS);
    checkTerms(request, rules, startsAt, endsAt, now);

    CatalogItem item = catalogClient.getItemForAuction(request.itemId());
    if (!item.sellerId().equals(sellerId)) {
      throw new NotItemOwnerException();
    }
    if (item.status() == CatalogItemStatus.IN_AUCTION) {
      throw new ItemAlreadyInAuctionException();
    }
    if (item.status() != CatalogItemStatus.APPROVED) {
      throw new ItemNotApprovedException();
    }

    UUID auctionId = UUID.randomUUID();
    AuctionScheduled event =
        new AuctionScheduled(
            auctionId,
            tenantId,
            item.id(),
            sellerId,
            item.title(),
            item.categoryCode(),
            item.thumbnailUrl(),
            // Two decimals in the event and the read model, whatever the client wrote (1500, 1500.0, 1.5E+3);
            // @Digits has already refused more than two decimals, so nothing is rounded.
            request.startingPrice().setScale(2),
            request.reservePrice() == null ? null : request.reservePrice().setScale(2),
            currency,
            startsAt,
            endsAt);
    try {
      return QuarkusTransaction.requiringNew().call(() -> write(event, rules, now));
    } catch (RuntimeException e) {
      if (Constraints.isUniqueViolation(e, Constraints.OPEN_AUCTION_PER_ITEM)) {
        // Another request scheduled this item between the check in write() and the insert.
        throw new ItemAlreadyInAuctionException();
      }
      throw e;
    }
  }

  private AuctionSummary write(AuctionScheduled event, AuctionRules rules, Instant now) {
    OpenAuctionEntity open = openAuctionRepository.findById(event.itemId());
    if (open != null) {
      // Sold: catalog-service still said APPROVED only because the AuctionEnded event has not reached it yet.
      throw open.isSold() ? new ItemNotApprovedException() : new ItemAlreadyInAuctionException();
    }
    // Flushed at once: a concurrent auction of the same item fails here, where schedule() can tell it apart.
    openAuctionRepository.persistAndFlush(new OpenAuctionEntity(event.itemId(), event.auctionId(), now, event.startsAt()));
    eventRepository.append(event.auctionId(), 1, event, now);
    projection.apply(event, 1, now);

    AuctionSummaryEntity summary = summaryRepository.findById(event.auctionId());
    LOG.infof("Auction %s scheduled for item %s (%s)", event.auctionId(), event.itemId(), summary.getStatus());
    return summaryMapper.toDto(summary, rules);
  }

  private static Instant startOf(AuctionCreateRequest request, Instant now) {
    Instant requested = request.startsAt();
    if (requested == null || !requested.isAfter(now)) {
      if (requested != null && requested.isBefore(now.minus(START_TOLERANCE))) {
        throw new InvalidAuctionException("startsAt: must not be in the past.");
      }
      return now;
    }
    return requested.truncatedTo(ChronoUnit.MILLIS);
  }

  private static void checkTerms(
      AuctionCreateRequest request, AuctionRules rules, Instant startsAt, Instant endsAt, Instant now) {
    Duration minDuration = rules.minDuration();
    Duration maxDuration = rules.maxDuration();
    Duration maxStartDelay = rules.maxStartDelay();
    if (startsAt.isAfter(now.plus(maxStartDelay))) {
      throw new InvalidAuctionException("startsAt: must be within " + describe(maxStartDelay) + ".");
    }
    // Measured from the start the seller asked for when it lay a little in the past (it then counts as now), so
    // "start 2 minutes ago, end an hour after it" is the one hour the seller meant.
    Instant measuredFrom = request.startsAt() != null && request.startsAt().isBefore(startsAt)
        ? request.startsAt()
        : startsAt;
    Duration duration = Duration.between(measuredFrom, endsAt);
    if (duration.compareTo(minDuration.minus(DURATION_SLACK)) < 0 || duration.compareTo(maxDuration) > 0) {
      throw new InvalidAuctionException(
          "endsAt: the auction must last from " + describe(minDuration) + " to " + describe(maxDuration) + ".");
    }
    if (request.reservePrice() != null && request.reservePrice().compareTo(request.startingPrice()) < 0) {
      throw new InvalidAuctionException("reservePrice: must not be below the starting price.");
    }
  }

  /** "14 days", "1 hour", "30 minutes": the limits as the error messages show them. */
  static String describe(Duration duration) {
    if (duration.toHours() >= 24 && duration.toHoursPart() == 0 && duration.toMinutesPart() == 0) {
      return plural(duration.toDays(), "day");
    }
    if (duration.toMinutes() >= 60 && duration.toMinutesPart() == 0) {
      return plural(duration.toHours(), "hour");
    }
    return plural(duration.toMinutes(), "minute");
  }

  private static String plural(long n, String unit) {
    return n + " " + unit + (n == 1 ? "" : "s");
  }
}
