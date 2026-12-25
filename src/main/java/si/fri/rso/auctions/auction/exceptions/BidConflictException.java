package si.fri.rso.auctions.auction.exceptions;

/** Other bids on the same auction kept getting in first; nothing was written, the bidder can try again. */
public class BidConflictException extends RuntimeException {

  public BidConflictException() {
    super("Many bids are coming in at this moment. Check the price and try again.");
  }
}
