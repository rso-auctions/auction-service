package si.fri.rso.auctions.auction.clients.catalog;

/**
 * catalog-service could not answer: down, overloaded, too slow, or the circuit breaker is open. The caller should
 * report a temporary failure (503) and let the user try again later.
 */
public class CatalogUnavailableException extends RuntimeException {

  public CatalogUnavailableException(String message) {
    super(message);
  }

  public CatalogUnavailableException(String message, Throwable cause) {
    super(message, cause);
  }
}
