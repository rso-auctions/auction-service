package si.fri.rso.auctions.auction.support;

import io.agroal.api.AgroalDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.UUID;

/** Moves the times of an auction of tenant avto, so tests need not wait for them. */
public final class AuctionTimes {

  private AuctionTimes() {}

  /** Changes startsAt or endsAt where it is stored: in the auction's events, from which the aggregate is rebuilt. */
  public static void set(AgroalDataSource dataSource, String auctionId, String field, Instant value)
      throws SQLException {
    UUID id = UUID.fromString(auctionId);
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement()) {
      statement.execute(
          "update tenant_avto.auction_events set payload = jsonb_set(payload, '{%s}', to_jsonb('%s'::text))"
                  .formatted(field, value)
              + " where stream_id = '%s' and payload ? '%s'".formatted(id, field));
      // Holds the old time; the events are read again without it.
      statement.execute("delete from tenant_avto.auction_snapshots where stream_id = '%s'".formatted(id));
    }
  }

  /** Makes AuctionLifecycle look at the auction in its next run, whatever its times are. */
  public static void makeDue(AgroalDataSource dataSource, String auctionId) throws SQLException {
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement()) {
      statement.execute(
          "update tenant_avto.open_auctions set due_at = now() - interval '1 minute' where auction_id = '%s'"
              .formatted(UUID.fromString(auctionId)));
    }
  }
}
