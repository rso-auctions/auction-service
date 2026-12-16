package si.fri.rso.auctions.auction.rules;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The rules one tenant's auctions follow right now: how long an auction may last, how far ahead it may be scheduled,
 * whether sellers may schedule at all (a feature flag the operator can turn off), and the bid increment table (used
 * by bidding). Immutable; {@link RulesRegistry} swaps the whole set when the rules file changes.
 */
public record AuctionRules(
    Duration minDuration,
    Duration maxDuration,
    Duration maxStartDelay,
    boolean schedulingEnabled,
    List<BidIncrement> bidIncrements) {

  public AuctionRules {
    // Not List.copyOf: a rules file may hold an empty entry (null), which validated() refuses with a message.
    bidIncrements = bidIncrements == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(bidIncrements));
  }

  /** Throws {@link IllegalArgumentException} naming the first rule that makes no sense. */
  AuctionRules validated() {
    if (minDuration == null || maxDuration == null || maxStartDelay == null) {
      throw new IllegalArgumentException("minDuration, maxDuration and maxStartDelay need a value");
    }
    for (BidIncrement increment : bidIncrements) {
      if (increment == null || increment.from() == null || increment.step() == null) {
        throw new IllegalArgumentException("every bid increment needs from and step");
      }
    }
    if (!minDuration.isPositive()) {
      throw new IllegalArgumentException("minDuration must be positive");
    }
    if (maxDuration.compareTo(minDuration) < 0) {
      throw new IllegalArgumentException("maxDuration must not be shorter than minDuration");
    }
    if (maxStartDelay.isNegative()) {
      throw new IllegalArgumentException("maxStartDelay must not be negative");
    }
    if (bidIncrements.isEmpty() || bidIncrements.getFirst().from().signum() != 0) {
      throw new IllegalArgumentException("bidIncrements must start at from: 0");
    }
    BigDecimal previous = null;
    for (BidIncrement increment : bidIncrements) {
      if (increment.step().signum() <= 0 || increment.step().scale() > 2 || increment.from().scale() > 2) {
        throw new IllegalArgumentException("bid increments are positive amounts with at most two decimals");
      }
      if (previous != null && increment.from().compareTo(previous) <= 0) {
        throw new IllegalArgumentException("bidIncrements must be in ascending order of from");
      }
      previous = increment.from();
    }
    return this;
  }

  /** The smallest step above {@code currentPrice}: the step of the last band that starts at or below it. */
  public BigDecimal stepFor(BigDecimal currentPrice) {
    BigDecimal step = bidIncrements.getFirst().step();
    for (BidIncrement increment : bidIncrements) {
      if (increment.from().compareTo(currentPrice) <= 0) {
        step = increment.step();
      }
    }
    return step;
  }
}
