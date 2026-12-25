package si.fri.rso.auctions.auction.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Last event of an auction: it is over, and this is how it ended.
 *
 * @param winnerId the buyer, only if the item was sold
 * @param finalPrice what the buyer pays, only if the item was sold
 * @param endedAt the end that applied, including soft-close extensions; the event itself is written a moment later
 */
public record AuctionEnded(
    UUID auctionId,
    String tenantId,
    UUID itemId,
    Outcome outcome,
    String winnerId,
    BigDecimal finalPrice,
    int bidCount,
    Instant endedAt)
    implements AuctionEvent {

  public static final String TYPE = "AuctionEnded";
  public static final int SCHEMA_VERSION = 1;

  /** Part of the stored event and of the contract with catalog-service: never rename a value. */
  public enum Outcome {
    SOLD,
    RESERVE_NOT_MET,
    NO_BIDS
  }

  @Override
  public String type() {
    return TYPE;
  }

  @Override
  public int schemaVersion() {
    return SCHEMA_VERSION;
  }
}
