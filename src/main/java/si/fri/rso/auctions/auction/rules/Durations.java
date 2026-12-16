package si.fri.rso.auctions.auction.rules;

import io.quarkus.runtime.configuration.DurationConverter;
import java.time.Duration;

/** Durations written as in Quarkus config (90m, 1h, 14d, or ISO-8601 PT1H), with the field name in errors. */
final class Durations {

  private Durations() {}

  static Duration parse(String field, String value) {
    Duration duration;
    try {
      duration = DurationConverter.parseDuration(value.strip());
    } catch (RuntimeException e) {
      duration = null;
    }
    // The converter returns null for an empty value.
    if (duration == null) {
      throw new IllegalArgumentException(field + ": not a duration: \"" + value + "\"");
    }
    return duration;
  }
}
