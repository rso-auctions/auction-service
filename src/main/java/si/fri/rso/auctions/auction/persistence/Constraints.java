package si.fri.rso.auctions.auction.persistence;

import org.hibernate.exception.ConstraintViolationException;

/** Tells which database constraint a failed write ran into. */
public final class Constraints {

  /** Primary key that keeps one open auction per item. */
  public static final String OPEN_AUCTION_PER_ITEM = "open_auctions_pkey";

  /** Unique (stream_id, version): two writers of one auction cannot both append. */
  public static final String EVENT_VERSION = "ux_auction_events_stream_version";

  /** PostgreSQL's SQL state for a unique violation. */
  private static final String UNIQUE_VIOLATION = "23505";

  private Constraints() {}

  /** Whether {@code e} was caused by exactly this unique constraint; any other violation is a bug, not a conflict. */
  public static boolean isUniqueViolation(Throwable e, String constraint) {
    for (Throwable t = e; t != null; t = t.getCause()) {
      if (t instanceof ConstraintViolationException violation) {
        return UNIQUE_VIOLATION.equals(violation.getSQLState())
            && violation.getConstraintName() != null
            && violation.getConstraintName().contains(constraint);
      }
    }
    return false;
  }
}
