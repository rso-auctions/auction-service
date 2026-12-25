package si.fri.rso.auctions.auction.lib.dto;

/** How an ended auction turned out. */
public enum AuctionOutcome {
  /** The highest bidder bought the item. */
  SOLD,
  /** There were bids, but none reached the reserve price. */
  RESERVE_NOT_MET,
  /** Nobody bid. */
  NO_BIDS
}
