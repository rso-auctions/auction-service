package si.fri.rso.auctions.auction.events;

import java.time.Instant;
import java.util.UUID;

/**
 * The auction's start time has come. Bids are accepted from startsAt on whether this event is already there or not;
 * it tells the read models and other services.
 */
public record AuctionStarted(UUID auctionId, String tenantId, UUID itemId, Instant startsAt, Instant endsAt)
    implements AuctionEvent {

  public static final String TYPE = "AuctionStarted";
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
