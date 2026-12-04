package si.fri.rso.auctions.auction.clients.catalog;

/** Moderation status of a catalog item, as auction-service sees it. */
public enum CatalogItemStatus {
  DRAFT,
  PENDING_REVIEW,
  APPROVED,
  REJECTED,
  IN_AUCTION,
  SOLD,
  /** A status added to the contract after this service was built; never accepted for an auction. */
  UNKNOWN
}
