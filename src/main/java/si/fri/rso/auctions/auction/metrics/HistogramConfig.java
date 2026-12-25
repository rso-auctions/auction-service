package si.fri.rso.auctions.auction.metrics;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.distribution.DistributionStatisticConfig;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;
import java.time.Duration;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Buckets for the timers whose percentiles the dashboards show. Percentiles must come from buckets: a p95 that each
 * replica computed for itself cannot be combined with another's. A few fixed buckets instead of Micrometer's 70 keep
 * Prometheus small.
 */
@Singleton
public class HistogramConfig {

  private static final Set<String> TIMERS = Set.of("http.server.requests", "auction.replay");

  private static final double[] BUCKETS =
      Stream.of(5, 10, 25, 50, 100, 250, 500, 1000, 2500, 5000, 10_000, 30_000)
          .mapToDouble(ms -> Duration.ofMillis(ms).toNanos())
          .toArray();

  @Produces
  @Singleton
  MeterFilter buckets() {
    return new MeterFilter() {
      @Override
      public DistributionStatisticConfig configure(Meter.Id id, DistributionStatisticConfig config) {
        return TIMERS.contains(id.getName())
            ? DistributionStatisticConfig.builder().serviceLevelObjectives(BUCKETS).build().merge(config)
            : config;
      }
    };
  }
}
