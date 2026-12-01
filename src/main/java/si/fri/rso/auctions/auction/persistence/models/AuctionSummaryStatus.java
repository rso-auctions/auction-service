package si.fri.rso.auctions.auction.persistence.models;

/**
 * Status as stored in the read model. Separate from the API enum, so renaming an API value never changes stored
 * data; the database allows exactly these values (check constraint ck_auction_summaries_status).
 */
public enum AuctionSummaryStatus {
  SCHEDULED,
  ACTIVE,
  ENDED,
  CANCELLED
}
