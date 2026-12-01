package si.fri.rso.auctions.auction.lib.dto;

/** Lifecycle of an auction. */
public enum AuctionStatus {
  /** Created, bidding has not started yet. */
  SCHEDULED,
  /** Accepting bids. */
  ACTIVE,
  /** Bidding closed; sold or not, depending on the reserve. */
  ENDED,
  /** Withdrawn before it ended. */
  CANCELLED
}
