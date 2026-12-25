package si.fri.rso.auctions.auction.exceptions;

import java.math.BigDecimal;

/** The bid does not beat the current price by an increment, or the bidder's own earlier maximum. */
public class BidTooLowException extends RuntimeException {

  private BidTooLowException(String message) {
    super(message);
  }

  public static BidTooLowException belowMinimum(BigDecimal minimum) {
    return new BidTooLowException("The bid must be at least " + minimum.setScale(2).toPlainString() + ".");
  }

  /** Shown only to the leader, who knows their own maximum. */
  public static BidTooLowException notAboveOwnMaximum(BigDecimal maximum) {
    return new BidTooLowException(
        "You already lead with a maximum of " + maximum.setScale(2).toPlainString() + "; a new one must be higher.");
  }
}
