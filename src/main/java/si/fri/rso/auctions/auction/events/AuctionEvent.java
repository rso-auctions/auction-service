package si.fri.rso.auctions.auction.events;

/**
 * An event of an auction stream. The type and the schema version are stored next to the JSON payload, so readers of
 * the log (projections, the relay to NATS) know how to read each payload, also after the record changes.
 */
public sealed interface AuctionEvent permits AuctionScheduled {

  String type();

  int schemaVersion();
}
