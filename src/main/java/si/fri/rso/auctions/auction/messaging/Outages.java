package si.fri.rso.auctions.auction.messaging;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * When a repeating failure is worth a log line: at once, then after {@link #LASTING} and every {@link #REPEAT} from
 * there on. A short interruption (a new pod before NATS is connected) therefore looks different from a lasting one.
 */
final class Outages {

  static final Duration LASTING = Duration.ofMinutes(2);
  static final Duration REPEAT = Duration.ofMinutes(1);

  private record Outage(Instant since, Instant nextLine) {}

  private final Map<String, Outage> outages = new ConcurrentHashMap<>();

  /** Notes a failure; returns how long they have lasted if a line is due now (zero for the first one). */
  Optional<Duration> failed(String key, Instant now) {
    Outage outage = outages.get(key);
    if (outage == null) {
      outages.put(key, new Outage(now, now.plus(LASTING)));
      return Optional.of(Duration.ZERO);
    }
    if (now.isBefore(outage.nextLine())) {
      return Optional.empty();
    }
    outages.put(key, new Outage(outage.since(), now.plus(REPEAT)));
    return Optional.of(Duration.between(outage.since(), now));
  }

  /** Ends the outage; returns whether there was one. */
  boolean recovered(String key) {
    return outages.remove(key) != null;
  }
}
