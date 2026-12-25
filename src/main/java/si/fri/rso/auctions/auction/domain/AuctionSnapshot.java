package si.fri.rso.auctions.auction.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * The whole state of an {@link Auction} after the event with the given version. It holds the leader's maximum, which
 * nobody but the leader may see, so it never leaves the write side.
 */
public record AuctionSnapshot(
    int version,
    UUID id,
    String tenantId,
    UUID itemId,
    String sellerId,
    BigDecimal reservePrice,
    Instant startsAt,
    Instant endsAt,
    BigDecimal price,
    String leaderId,
    BigDecimal leaderMax,
    int bidCount,
    boolean started,
    boolean ended,
    boolean sold) {

  /**
   * Raise it with every change of this record or of what {@link Auction#apply} does with an event: snapshots made by
   * older code are then ignored, and the state is computed from the events again. While old and new pods run side by
   * side during an update, each replaces the other's snapshots, so bids on long auctions are slower for that time.
   */
  public static final int SCHEMA_VERSION = 1;
}
