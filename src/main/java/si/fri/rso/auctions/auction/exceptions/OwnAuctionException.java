package si.fri.rso.auctions.auction.exceptions;

/** Sellers may not bid on their own auctions. */
public class OwnAuctionException extends RuntimeException {

  public OwnAuctionException() {
    super("You cannot bid on your own auction.");
  }
}
