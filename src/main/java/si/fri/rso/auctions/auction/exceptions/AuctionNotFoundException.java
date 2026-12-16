package si.fri.rso.auctions.auction.exceptions;

/** The tenant has no auction with this id. */
public class AuctionNotFoundException extends RuntimeException {

  public AuctionNotFoundException() {
    super("Auction not found.");
  }
}
