package si.fri.rso.auctions.auction.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * A bid was accepted. It records the outcome (price, leader, end) as decided when the bid came in, not only the bid
 * itself: reading the event again never applies the bid increment table or the soft close, which may have changed
 * since.
 *
 * @param maxAmount the most this bidder is willing to pay; secret, shown only to the bidder
 * @param price current price after the bid
 * @param leaderId who leads after the bid: this bidder, or the earlier leader whose maximum was higher
 * @param endsAt end of the auction after the bid; later than before if the soft close extended it
 * @param bidCount bids visible to everyone so far; a leader who only raises their own maximum is not counted
 */
public record BidPlaced(
    UUID auctionId,
    String tenantId,
    UUID itemId,
    String bidderId,
    BigDecimal maxAmount,
    BigDecimal price,
    String leaderId,
    boolean reserveMet,
    Instant endsAt,
    int bidCount)
    implements AuctionEvent {

  public static final String TYPE = "BidPlaced";
  public static final int SCHEMA_VERSION = 1;

  @Override
  public String type() {
    return TYPE;
  }

  @Override
  public int schemaVersion() {
    return SCHEMA_VERSION;
  }
}
