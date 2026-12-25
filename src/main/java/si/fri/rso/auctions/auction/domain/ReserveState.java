package si.fri.rso.auctions.auction.domain;

/** What everyone may know about the hidden reserve price. Stored in the read model (ck_auction_summaries_reserve). */
public enum ReserveState {
  /** The auction has no reserve. */
  NONE,
  /** There is a reserve and no bid has reached it yet: at this price the item would not be sold. */
  NOT_MET,
  /** The highest bid reaches the reserve. */
  MET
}
