package si.fri.rso.auctions.auction.lib.dto;

/** Whether the hidden reserve price has been reached; the price itself is never shown. */
public enum ReserveStatus {
  /** No reserve: the highest bid wins. */
  NONE,
  /** Below the reserve: at this price the item would not be sold. */
  NOT_MET,
  /** The highest bid reaches the reserve. */
  MET
}
