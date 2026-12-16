package si.fri.rso.auctions.auction.exceptions;

/** The item belongs to another seller; only its owner may put it up for auction. */
public class NotItemOwnerException extends RuntimeException {

  public NotItemOwnerException() {
    super("Only the item's seller can put it up for auction.");
  }
}
