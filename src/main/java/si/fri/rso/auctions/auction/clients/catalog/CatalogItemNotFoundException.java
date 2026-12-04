package si.fri.rso.auctions.auction.clients.catalog;

import java.util.UUID;

/** catalog-service has no such item for the current tenant. A business answer: never retried. */
public class CatalogItemNotFoundException extends RuntimeException {

  public CatalogItemNotFoundException(UUID itemId) {
    super("Catalog item " + itemId + " not found.");
  }
}
