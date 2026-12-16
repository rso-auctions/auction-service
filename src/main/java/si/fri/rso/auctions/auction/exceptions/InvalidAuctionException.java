package si.fri.rso.auctions.auction.exceptions;

/** Auction terms that are each valid but do not fit together or with now (times, reserve below the start). */
public class InvalidAuctionException extends RuntimeException {

  public InvalidAuctionException(String message) {
    super(message);
  }
}
