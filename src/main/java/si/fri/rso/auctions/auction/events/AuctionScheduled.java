package si.fri.rso.auctions.auction.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * First event of every auction stream: the seller put an item up for auction. It carries the snapshot of the item
 * taken from catalog-service at that moment, so the auction does not depend on later changes in the catalog.
 *
 * @param reservePrice hidden minimum, or {@code null} for an auction without reserve
 * @param thumbnailUrl or {@code null}
 */
public record AuctionScheduled(
    UUID auctionId,
    String tenantId,
    UUID itemId,
    String sellerId,
    String title,
    String categoryCode,
    String thumbnailUrl,
    BigDecimal startingPrice,
    BigDecimal reservePrice,
    String currency,
    Instant startsAt,
    Instant endsAt)
    implements AuctionEvent {

  public static final String TYPE = "AuctionScheduled";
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
