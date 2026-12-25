package si.fri.rso.auctions.auction.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import java.util.Locale;
import java.util.function.Supplier;
import si.fri.rso.auctions.auction.tenancy.TenantRegistry;

/**
 * What the service measures about bidding, beside Quarkus' own metrics (HTTP requests, JVM, connection pool). Tags
 * have few values (tenant, result); an auction or user id would create a new time series for each one.
 */
@ApplicationScoped
public class AuctionMetrics {

  /** How a bid ended. */
  public enum BidOutcome {
    ACCEPTED,
    TOO_LOW,
    NOT_ACTIVE,
    OWN_AUCTION,
    /** Lost to other writers in every attempt. */
    CONFLICT,
    /** No such auction, or a failure of the service. */
    OTHER
  }

  private final MeterRegistry registry;
  private final TenantRegistry tenants;

  public AuctionMetrics(MeterRegistry registry, TenantRegistry tenants) {
    this.registry = registry;
    this.tenants = tenants;
  }

  /**
   * Counters exist from the start, at 0. One that appeared only with its first event would start at 1, and Prometheus
   * would see no increase: exactly the first rare failure would be missing in the graphs.
   */
  void onStart(@Observes StartupEvent event) {
    for (String tenant : tenants.ids()) {
      for (BidOutcome outcome : BidOutcome.values()) {
        bids(tenant, outcome);
      }
      conflicts(tenant);
    }
  }

  public void bid(String tenant, BidOutcome outcome) {
    bids(tenant, outcome).increment();
  }

  /** An attempt that found its version taken; the bid is tried again, or given up after the last attempt. */
  public void bidConflict(String tenant) {
    conflicts(tenant).increment();
  }

  private Counter bids(String tenant, BidOutcome outcome) {
    return registry.counter("auction.bids", "tenant", tenant, "outcome", outcome.name().toLowerCase(Locale.ROOT));
  }

  private Counter conflicts(String tenant) {
    return registry.counter("auction.bid.conflicts", "tenant", tenant);
  }

  /** Times rebuilding an auction from its events, the part of a bid that grows with the length of the stream. */
  public <T> T timeReplay(String tenant, Supplier<T> replay) {
    return Timer.builder("auction.replay")
        .description("Reading an auction's events and rebuilding it from them, per bid attempt")
        .tag("tenant", tenant)
        .register(registry)
        .record(replay);
  }

  public void eventsReplayed(String tenant, int events) {
    DistributionSummary.builder("auction.replay.events")
        .description("Events read to rebuild an auction, per bid attempt")
        .tag("tenant", tenant)
        .register(registry)
        .record(events);
  }
}
