package si.fri.rso.auctions.auction.lifecycle;

import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.jboss.logging.Logger;
import si.fri.rso.auctions.auction.domain.Auction;
import si.fri.rso.auctions.auction.events.AuctionEvent;
import si.fri.rso.auctions.auction.logging.LogContext;
import si.fri.rso.auctions.auction.persistence.AuctionStore;
import si.fri.rso.auctions.auction.persistence.AuctionStore.StoredAuction;
import si.fri.rso.auctions.auction.persistence.Constraints;
import si.fri.rso.auctions.auction.persistence.OpenAuctionRepository;
import si.fri.rso.auctions.auction.persistence.models.OpenAuctionEntity;
import si.fri.rso.auctions.auction.projections.AuctionProjection;
import si.fri.rso.auctions.auction.tenancy.TenantRegistry;
import si.fri.rso.auctions.auction.tenancy.TenantScope;

/**
 * Starts and ends auctions when their time comes, for every tenant.
 *
 * <p>open_auctions says which auctions to look at (due_at); what happens is decided by the auction itself, rebuilt
 * from its events. So an auction that a late bid extended is not ended, only looked at again later, and running
 * twice changes nothing. Each auction has a transaction of its own; its row is locked, and other replicas skip locked
 * rows, so they share the work instead of repeating it. A bid written at the same moment wins or loses on the event's
 * version like any other (BiddingServiceImpl): if it wins, the next run ends the auction with that bid in it.
 */
@ApplicationScoped
public class AuctionLifecycle {

  private static final Logger LOG = Logger.getLogger(AuctionLifecycle.class);

  /** Auctions of one tenant per run; more of them wait for the next run, a second later. */
  private static final int BATCH = 100;

  private final TenantRegistry tenants;
  private final TenantScope tenantScope;
  private final OpenAuctionRepository openAuctions;
  private final AuctionStore store;
  private final AuctionProjection projection;

  /** Tenants whose due auctions could not be read in the last run: an outage is logged once, not every second. */
  private final Set<String> failing = ConcurrentHashMap.newKeySet();

  public AuctionLifecycle(
      TenantRegistry tenants,
      TenantScope tenantScope,
      OpenAuctionRepository openAuctions,
      AuctionStore store,
      AuctionProjection projection) {
    this.tenants = tenants;
    this.tenantScope = tenantScope;
    this.openAuctions = openAuctions;
    this.store = store;
    this.projection = projection;
  }

  @Scheduled(
      every = "${rso.auctions.lifecycle-interval}",
      delayed = "${rso.auctions.lifecycle-interval}",
      concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
  void tick() {
    run();
  }

  /** Starts and ends what is due, for every tenant. A failure of one auction or tenant does not hold up the others. */
  public void run() {
    for (String tenant : tenants.ids()) {
      try (var _ = LogContext.withTenant(tenant)) {
        run(tenant);
      }
    }
  }

  private void run(String tenant) {
    try {
      List<UUID> due =
          tenantScope.call(
              tenant, () -> QuarkusTransaction.requiringNew().call(() -> openAuctions.dueIds(now(), BATCH)));
      for (UUID auctionId : due) {
        tenantScope.run(tenant, () -> advanceSafely(tenant, auctionId));
      }
      if (failing.remove(tenant)) {
        LOG.infof("Tenant %s: auctions start and end again", tenant);
      }
    } catch (Exception e) {
      if (failing.add(tenant)) {
        LOG.errorf(e, "Tenant %s: due auctions cannot be read; trying again every run", tenant);
      }
    }
  }

  private void advanceSafely(String tenant, UUID auctionId) {
    try {
      QuarkusTransaction.requiringNew().run(() -> advance(tenant, auctionId));
    } catch (RuntimeException e) {
      if (Constraints.isUniqueViolation(e, Constraints.EVENT_VERSION)) {
        LOG.debugf("Auction %s: a bid was written first; looked at again in the next run", auctionId);
      } else {
        LOG.errorf(e, "Auction %s of tenant %s cannot be started or ended now", auctionId, tenant);
      }
    }
  }

  private void advance(String tenant, UUID auctionId) {
    Instant now = now();
    OpenAuctionEntity open = openAuctions.lockDue(auctionId, now);
    if (open == null) {
      return; // another replica has it, or has just finished with it
    }
    StoredAuction stored = store.find(auctionId).orElseThrow();
    Auction auction = stored.auction();

    List<AuctionEvent> happened = new ArrayList<>();
    auction.start(now).ifPresent(event -> record(stored, event, now, happened));
    auction.end(now).ifPresent(event -> record(stored, event, now, happened));

    if (auction.isEnded() && !auction.isSold()) {
      openAuctions.delete(open); // the item may be auctioned again
    } else {
      open.setDueAt(auction.nextDueAt()); // never again for a sold item, whose row keeps it from another auction
    }
    happened.forEach(event -> LOG.infof("Auction %s of tenant %s: %s", auctionId, tenant, event.type()));
  }

  private void record(StoredAuction stored, AuctionEvent event, Instant now, List<AuctionEvent> happened) {
    store.append(stored, event, now);
    projection.apply(event, stored.auction().version(), now);
    happened.add(event);
  }

  private static Instant now() {
    return Instant.now().truncatedTo(ChronoUnit.MILLIS);
  }
}
