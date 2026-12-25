package si.fri.rso.auctions.auction.support;

import io.agroal.api.AgroalDataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import si.fri.rso.auctions.auction.tenancy.TenantRegistry;

/** Writes read-model rows straight into a tenant schema, where otherwise only AuctionProjection writes. Test use only. */
public final class AuctionSummaryRows {

  private AuctionSummaryRows() {}

  public static UUID insert(
      AgroalDataSource dataSource, String tenantId, String title, String status, Instant endsAt)
      throws SQLException {
    UUID id = UUID.randomUUID();
    String sql =
        "insert into "
            + TenantRegistry.schemaFor(tenantId)
            + ".auction_summaries"
            + " (id, item_id, title, status, current_price, currency, starts_at, ends_at, last_event_version, updated_at)"
            + " values (?, ?, ?, ?, 4500.50, 'EUR', now() - interval '1 day', ?, 1, now())";
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setObject(1, id);
      statement.setObject(2, UUID.randomUUID());
      statement.setString(3, title);
      statement.setString(4, status);
      // An explicit UTC offset, so the stored instant does not depend on the JVM's time zone.
      statement.setObject(5, endsAt.atOffset(ZoneOffset.UTC));
      statement.executeUpdate();
    }
    return id;
  }

  /** Deletes all auctions of every given tenant: events and read models. */
  public static void deleteAll(AgroalDataSource dataSource, String... tenantIds) throws SQLException {
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement()) {
      for (String tenantId : tenantIds) {
        for (String table :
            new String[] {
              "auction_events", "auction_snapshots", "open_auctions", "auction_summaries", "auction_bids", "auction_bidders"
            }) {
          statement.execute("delete from " + TenantRegistry.schemaFor(tenantId) + "." + table);
        }
      }
    }
  }
}
