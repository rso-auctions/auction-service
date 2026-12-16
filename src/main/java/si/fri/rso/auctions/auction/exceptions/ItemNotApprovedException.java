package si.fri.rso.auctions.auction.exceptions;

/** The item is not approved by a moderator (draft, under review, rejected or sold). */
public class ItemNotApprovedException extends RuntimeException {

  public ItemNotApprovedException() {
    super("Only items approved by a moderator can go to auction.");
  }
}
