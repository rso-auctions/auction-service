package si.fri.rso.auctions.auction.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import si.fri.rso.auctions.auction.domain.Auction;
import si.fri.rso.auctions.auction.events.AuctionEvent;
import si.fri.rso.auctions.auction.events.AuctionScheduled;
import si.fri.rso.auctions.auction.events.AuctionStarted;
import si.fri.rso.auctions.auction.events.BidPlaced;
import si.fri.rso.auctions.auction.persistence.AuctionStore.StoredAuction;
import si.fri.rso.auctions.auction.support.AuctionSummaryRows;
import si.fri.rso.auctions.auction.tenancy.TenantScope;

/** Snapshots are only a shortcut: with, without or with an unusable one, the auction is the same. Interval here: 3. */
@QuarkusTest
class AuctionStoreTest {

  private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MILLIS);
  private static final Instant END = NOW.plus(Duration.ofDays(1));
  private static final UUID ITEM = UUID.randomUUID();

  @Inject AuctionStore store;
  @Inject AuctionEventRepository events;
  @Inject TenantScope tenantScope;
  @Inject AgroalDataSource dataSource;

  private final UUID id = UUID.randomUUID();

  @AfterEach
  void reset() throws SQLException {
    AuctionSummaryRows.deleteAll(dataSource, "avto");
  }

  private <T> T inTransaction(Supplier<T> work) {
    return tenantScope.call("avto", () -> QuarkusTransaction.requiringNew().call(work::get));
  }

  private StoredAuction find() {
    return inTransaction(() -> store.find(id).orElseThrow());
  }

  private void append(AuctionEvent event) {
    inTransaction(
        () -> {
          store.append(store.find(id).orElseThrow(), event, NOW);
          return null;
        });
  }

  private void changeSnapshot(String set) throws SQLException {
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement()) {
      int rows =
          statement.executeUpdate(
              "update tenant_avto.auction_snapshots set " + set + " where stream_id = '" + id + "'");
      assertEquals(1, rows);
    }
  }

  /** Version 1 scheduled, 2 started, then bids up to the given version. */
  private void auctionWithVersion(int version) {
    AuctionEvent scheduled =
        new AuctionScheduled(
            id,
            "avto",
            ITEM,
            "seller",
            "Golf",
            "VEHICLES",
            null,
            new BigDecimal("100.00"),
            new BigDecimal("150.00"),
            "EUR",
            NOW,
            END);
    inTransaction(() -> events.append(id, 1, scheduled, NOW));
    append(new AuctionStarted(id, "avto", ITEM, NOW, END));
    for (int i = 1; i <= version - 2; i++) {
      append(
          new BidPlaced(
              id,
              "avto",
              ITEM,
              "bidder-" + i % 2,
              new BigDecimal(100 + 20 * i + ".00"),
              new BigDecimal(100 + 10 * i + ".50"),
              "bidder-" + i % 2,
              i > 2,
              END.plusSeconds(i),
              i));
    }
  }

  /** Everything the auction knows, field by field: a field missing from the snapshot must show, too. */
  private static void assertSame(Auction expected, Auction actual) {
    for (Field field : Auction.class.getDeclaredFields()) {
      field.setAccessible(true);
      try {
        assertEquals(field.get(expected), field.get(actual), field.getName());
      } catch (IllegalAccessException e) {
        throw new AssertionError(e);
      }
    }
  }

  private Auction fromAllEvents() {
    return Auction.from(inTransaction(() -> events.load(id, 0, 100)));
  }

  @Test
  void aSnapshotAloneRestoresEverything() {
    auctionWithVersion(6);
    StoredAuction stored = find();
    assertEquals(6, stored.snapshotVersion());
    assertEquals(0, stored.eventsRead());
    assertSame(fromAllEvents(), stored.auction());
  }

  @Test
  void readsOnlyTheEventsAfterTheSnapshot() {
    auctionWithVersion(8);
    StoredAuction stored = find();
    assertEquals(6, stored.snapshotVersion());
    assertEquals(2, stored.eventsRead());
    assertSame(fromAllEvents(), stored.auction());
  }

  @Test
  void ignoresASnapshotOfOlderCodeAndReplacesIt() throws SQLException {
    auctionWithVersion(6);
    // Readable, but wrong for today's code: using it would show in the price.
    changeSnapshot("schema_version = 0, state = jsonb_set(state, '{price}', '1')");
    StoredAuction stored = find();
    assertEquals(0, stored.snapshotVersion());
    assertSame(fromAllEvents(), stored.auction());

    append(new AuctionStarted(id, "avto", ITEM, NOW, END));
    assertEquals(7, find().snapshotVersion());
  }

  @Test
  void usesTheEventsWhenTheSnapshotCannotBeRead() throws SQLException {
    auctionWithVersion(6);
    changeSnapshot("state = state - 'leaderMax'");
    StoredAuction stored = find();
    assertEquals(0, stored.snapshotVersion());
    assertSame(fromAllEvents(), stored.auction());
  }

  @Test
  void findsNothingForAnUnknownAuction() {
    assertTrue(inTransaction(() -> store.find(UUID.randomUUID())).isEmpty());
  }
}
