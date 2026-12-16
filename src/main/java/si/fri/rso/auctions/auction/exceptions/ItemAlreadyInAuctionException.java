package si.fri.rso.auctions.auction.exceptions;

/** The item already has a scheduled or running auction. */
public class ItemAlreadyInAuctionException extends RuntimeException {

  public ItemAlreadyInAuctionException() {
    super("The item already has a scheduled or running auction.");
  }
}
