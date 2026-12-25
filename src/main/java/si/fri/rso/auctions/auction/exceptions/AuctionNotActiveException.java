package si.fri.rso.auctions.auction.exceptions;

/** A bid before the auction started or after it ended. */
public class AuctionNotActiveException extends RuntimeException {

  public AuctionNotActiveException() {
    super("The auction is not accepting bids: it has not started yet or is over.");
  }
}
