package si.fri.rso.auctions.auction.metrics;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import org.jboss.logging.Logger;
import si.fri.rso.auctions.auction.live.LiveAuctions;
import si.fri.rso.auctions.auction.logging.LogContext;
import si.fri.rso.auctions.auction.tenancy.TenantRegistry;
import si.fri.rso.auctions.auction.tenancy.TenantScope;

/**
 * Gauges read from the database every 15 s: running auctions, and events waiting for NATS. Every replica reports the
 * same numbers, so dashboards take the maximum over the replicas, not the sum. The open live streams are the
 * replica's own.
 */
@ApplicationScoped
public class StateMetrics {

  private static final Logger LOG = Logger.getLogger(StateMetrics.class);

  private final MeterRegistry registry;
  private final TenantRegistry tenants;
  private final TenantScope tenantScope;
  private final EntityManager entityManager;
  private final Map<String, AtomicReference<Double>> values = new ConcurrentHashMap<>();
  /** Tenants whose last reading failed: an outage is logged once, not every 15 s. */
  private final Set<String> failing = ConcurrentHashMap.newKeySet();

  public StateMetrics(
      MeterRegistry registry,
      TenantRegistry tenants,
      TenantScope tenantScope,
      EntityManager entityManager,
      LiveAuctions liveAuctions) {
    this.registry = registry;
    this.tenants = tenants;
    this.tenantScope = tenantScope;
    this.entityManager = entityManager;
    Gauge.builder("auction.live.streams", liveAuctions, LiveAuctions::watcherCount)
        .description("Open live price streams (SSE) of this replica")
        .register(registry);
  }

  @Scheduled(every = "15s", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
  public void refresh() {
    for (String tenant : tenants.ids()) {
      try (var _ = LogContext.withTenant(tenant)) {
        read(tenant);
      }
    }
  }

  private void read(String tenant) {
    try {
      tenantScope.run(
          tenant,
          () ->
              QuarkusTransaction.requiringNew()
                  .run(
                      () -> {
                        set(
                            "auction.active",
                            tenant,
                            count("select count(*) from auction_summaries where status = 'ACTIVE'"));
                        set(
                            "auction.events.unpublished",
                            tenant,
                            count("select count(*) from auction_events where published_at is null"));
                      }));
      if (failing.remove(tenant)) {
        LOG.infof("Tenant %s: metrics are read again", tenant);
      }
    } catch (RuntimeException e) {
      // No value instead of the last one, which would look current: a frozen 0 says that all is well.
      set("auction.active", tenant, Double.NaN);
      set("auction.events.unpublished", tenant, Double.NaN);
      if (failing.add(tenant)) {
        LOG.warnf("Tenant %s: metrics cannot be read from the database: %s", tenant, e);
      }
    }
  }

  private long count(String sql) {
    return ((Number) entityManager.createNativeQuery(sql).getSingleResult()).longValue();
  }

  private void set(String name, String tenant, double value) {
    values.computeIfAbsent(name + " " + tenant, key -> gauge(name, tenant)).set(value);
  }

  private AtomicReference<Double> gauge(String name, String tenant) {
    AtomicReference<Double> value = new AtomicReference<>(Double.NaN);
    Gauge.builder(name, value, AtomicReference::get).tag("tenant", tenant).register(registry);
    return value;
  }
}
