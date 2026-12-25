package si.fri.rso.auctions.auction.events;

import java.util.UUID;

/**
 * An event of an auction stream. The type and the schema version are stored next to the JSON payload, so readers of
 * the log (projections, the relay to NATS) know how to read each payload, also after the record changes.
 */
public sealed interface AuctionEvent permits AuctionScheduled, AuctionStarted, BidPlaced, AuctionEnded {

  /** The auction, i.e. the stream the event belongs to. */
  UUID auctionId();


  String type();

  int schemaVersion();
}
