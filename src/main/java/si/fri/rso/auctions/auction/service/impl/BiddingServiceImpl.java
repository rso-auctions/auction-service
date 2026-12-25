package si.fri.rso.auctions.auction.service.impl;

import io.quarkus.narayana.jta.QuarkusTransaction;
import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;
import si.fri.rso.auctions.auction.domain.Auction;
import si.fri.rso.auctions.auction.events.AuctionEvent;
import si.fri.rso.auctions.auction.events.BidPlaced;
import si.fri.rso.auctions.auction.exceptions.AuctionNotActiveException;
import si.fri.rso.auctions.auction.exceptions.AuctionNotFoundException;
import si.fri.rso.auctions.auction.exceptions.BidConflictException;
import si.fri.rso.auctions.auction.lib.dto.BidRequest;
import si.fri.rso.auctions.auction.lib.dto.BidResult;
import si.fri.rso.auctions.auction.mappers.BidMapper;
import si.fri.rso.auctions.auction.persistence.AuctionEventRepository;
import si.fri.rso.auctions.auction.persistence.Constraints;
import si.fri.rso.auctions.auction.projections.AuctionProjection;
import si.fri.rso.auctions.auction.exceptions.BidTooLowException;
import si.fri.rso.auctions.auction.exceptions.OwnAuctionException;
import si.fri.rso.auctions.auction.metrics.AuctionMetrics;
import si.fri.rso.auctions.auction.metrics.AuctionMetrics.BidOutcome;
import si.fri.rso.auctions.auction.rules.AuctionRules;
import si.fri.rso.auctions.auction.rules.RulesRegistry;
import si.fri.rso.auctions.auction.security.CurrentUser;
import si.fri.rso.auctions.auction.service.BiddingService;
import si.fri.rso.auctions.auction.tenancy.TenantContext;

/**
 * Default implementation of {@link BiddingService}. One attempt is one transaction: rebuild the auction from its
 * events, let it decide, append the event as the next version, update the read models.
 *
 * <p>Two bids at the same moment both read version n and both try to append n + 1. The unique (stream_id, version)
 * lets one through; the other starts again on the new state, where its bid may still lead, or be too low by now. No
 * lock is held while deciding, and no bid is ever judged against a price that was no longer current.
 */
@ApplicationScoped
public class BiddingServiceImpl implements BiddingService {

  private static final Logger LOG = Logger.getLogger(BiddingServiceImpl.class);

  private final AuctionEventRepository eventRepository;
  private final AuctionProjection projection;
  private final RulesRegistry rulesRegistry;
  private final CurrentUser currentUser;
  private final TenantContext tenantContext;
  private final BidMapper bidMapper;
  private final AuctionMetrics metrics;
  private final int attempts;

  public BiddingServiceImpl(
      AuctionEventRepository eventRepository,
      AuctionProjection projection,
      RulesRegistry rulesRegistry,
      CurrentUser currentUser,
      TenantContext tenantContext,
      BidMapper bidMapper,
      AuctionMetrics metrics,
      @ConfigProperty(name = "rso.auctions.bid-attempts") int attempts) {
    this.eventRepository = eventRepository;
    this.projection = projection;
    this.rulesRegistry = rulesRegistry;
    this.currentUser = currentUser;
    this.tenantContext = tenantContext;
    this.bidMapper = bidMapper;
    this.metrics = metrics;
    this.attempts = attempts;
  }

  @Override
  public BidResult bid(UUID auctionId, BidRequest request) {
    String tenant = tenantContext.getTenantId().orElseThrow();
    BidOutcome outcome = BidOutcome.OTHER; // also for an Error, which nobody catches here
    try {
      BidResult result = bid(tenant, auctionId, request);
      outcome = BidOutcome.ACCEPTED;
      return result;
    } catch (RuntimeException e) {
      outcome = outcomeOf(e);
      throw e;
    } finally {
      metrics.bid(tenant, outcome);
    }
  }

  private static BidOutcome outcomeOf(RuntimeException e) {
    return switch (e) {
      case BidTooLowException x -> BidOutcome.TOO_LOW;
      case AuctionNotActiveException x -> BidOutcome.NOT_ACTIVE;
      case OwnAuctionException x -> BidOutcome.OWN_AUCTION;
      case BidConflictException x -> BidOutcome.CONFLICT;
      default -> BidOutcome.OTHER;
    };
  }

  private BidResult bid(String tenant, UUID auctionId, BidRequest request) {
    String bidderId = currentUser.requireId();
    AuctionRules rules = rulesRegistry.forTenant(tenant);
    // @Digits has already refused more than two decimals, so nothing is rounded.
    BigDecimal maxAmount = request.maxAmount().setScale(2);

    for (int attempt = 1; ; attempt++) {
      try {
        return QuarkusTransaction.requiringNew().call(() -> place(tenant, auctionId, bidderId, maxAmount, rules));
      } catch (RuntimeException e) {
        if (!Constraints.isUniqueViolation(e, Constraints.EVENT_VERSION)) {
          throw e;
        }
        metrics.bidConflict(tenant);
        LOG.debugf("Auction %s: another event was written first (attempt %d)", auctionId, attempt);
        if (attempt >= attempts) {
          throw new BidConflictException();
        }
        pause(attempt);
      }
    }
  }

  private BidResult place(
      String tenant, UUID auctionId, String bidderId, BigDecimal maxAmount, AuctionRules rules) {
    Auction auction = metrics.timeReplay(tenant, () -> load(auctionId));
    metrics.eventsReplayed(tenant, auction.version());
    Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);

    BidPlaced event = auction.bid(bidderId, maxAmount, rules, now);
    auction.apply(event);
    eventRepository.append(auctionId, auction.version(), event, now);
    projection.apply(event, auction.version(), now);

    boolean leading = bidderId.equals(auction.leaderId());
    LOG.debugf("Auction %s: bid %d accepted, leading %s", auctionId, auction.version(), leading);
    return new BidResult(
        auctionId,
        leading,
        maxAmount,
        auction.price(),
        rules.minimumBid(auction.price(), auction.bidCount()),
        auction.bidCount(),
        bidMapper.toStatus(auction.reserve()),
        auction.endsAt());
  }

  private Auction load(UUID auctionId) {
    List<AuctionEvent> events = eventRepository.load(auctionId);
    if (events.isEmpty()) {
      throw new AuctionNotFoundException();
    }
    return Auction.from(events);
  }

  /** A short random pause that grows with each attempt, so competing bids do not collide in step again. */
  private static void pause(int attempt) {
    try {
      Thread.sleep(ThreadLocalRandom.current().nextLong(5, 20L * attempt + 6));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new BidConflictException();
    }
  }
}
