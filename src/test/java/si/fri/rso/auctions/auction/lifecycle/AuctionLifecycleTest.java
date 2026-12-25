package si.fri.rso.auctions.auction.lifecycle;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.ValidatableResponse;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import si.fri.rso.auctions.auction.clients.catalog.FakeCatalog;
import si.fri.rso.auctions.auction.security.Roles;
import si.fri.rso.auctions.auction.support.AuctionSummaryRows;
import si.fri.rso.auctions.auction.support.AuctionTimes;
import si.fri.rso.auctions.auction.support.TestTokens;
import si.fri.rso.auctions.auction.tenancy.TenantRequestFilter;

/** Auctions starting and ending on time. The scheduler is off in tests: runs by hand. */
@QuarkusTest
class AuctionLifecycleTest {

  @Inject AuctionLifecycle lifecycle;
  @Inject FakeCatalog catalog;
  @Inject AgroalDataSource dataSource;

  @BeforeEach
  @AfterEach
  void reset() throws SQLException {
    catalog.reset();
    AuctionSummaryRows.deleteAll(dataSource, "avto", "tech");
  }

  private static RequestSpecification as(String user, String role) {
    return given()
        .header(TenantRequestFilter.TENANT_HEADER, "avto")
        .auth()
        .oauth2(TestTokens.user().subject(user).roles(role).sign())
        .contentType(ContentType.JSON);
  }

  private static String schedule(UUID itemId, Integer reservePrice, Instant startsAt) {
    return trySchedule(itemId, reservePrice, startsAt).statusCode(201).extract().path("id");
  }

  private static ValidatableResponse trySchedule(UUID itemId, Integer reservePrice, Instant startsAt) {
    Map<String, Object> body = new HashMap<>();
    body.put("itemId", itemId);
    body.put("startingPrice", 100);
    body.put("reservePrice", reservePrice);
    body.put("startsAt", startsAt == null ? null : startsAt.toString());
    body.put("endsAt", Instant.now().plus(Duration.ofDays(3)).toString());
    return as("seller-1", Roles.SELLER).body(body).post("/api/v1/auctions").then();
  }

  private static ValidatableResponse bid(String auctionId, String bidder, int max) {
    return as(bidder, Roles.BIDDER).body(Map.of("maxAmount", max)).post("/api/v1/auctions/" + auctionId + "/bids")
        .then();
  }

  private static ValidatableResponse auction(String id) {
    return given().header(TenantRequestFilter.TENANT_HEADER, "avto").get("/api/v1/auctions/" + id).then()
        .statusCode(200);
  }

  /** The auction's time is up: its end passed a second ago, and the lifecycle looks at it. */
  private void timeIsUp(String auctionId) throws SQLException {
    AuctionTimes.set(dataSource, auctionId, "endsAt", Instant.now().minusSeconds(1));
    AuctionTimes.makeDue(dataSource, auctionId);
  }

  private List<String> column(String sql) throws SQLException {
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement();
        ResultSet rows = statement.executeQuery(sql)) {
      List<String> values = new ArrayList<>();
      while (rows.next()) {
        values.add(rows.getString(1));
      }
      return values;
    }
  }

  private List<String> events(String auctionId) throws SQLException {
    return column(
        "select type from tenant_avto.auction_events where stream_id = '" + auctionId + "' order by version");
  }

  @Test
  void startsAScheduledAuctionOnTime() throws SQLException {
    String id = schedule(UUID.randomUUID(), null, Instant.now().plus(Duration.ofDays(1)));
    lifecycle.run();
    auction(id).body("status", is("SCHEDULED"));

    AuctionTimes.set(dataSource, id, "startsAt", Instant.now().minusSeconds(1));
    AuctionTimes.makeDue(dataSource, id);
    lifecycle.run();

    auction(id).body("status", is("ACTIVE")).body("outcome", nullValue());
    assertEquals(List.of("AuctionScheduled", "AuctionStarted"), events(id));
    lifecycle.run();
    assertEquals(2, events(id).size(), "running again changes nothing");
  }

  @Test
  void sellsToTheHighestBidder() throws SQLException {
    String id = schedule(UUID.randomUUID(), 150, null);
    lifecycle.run();
    bid(id, "ana", 200).statusCode(200);
    bid(id, "bor", 300).statusCode(200);
    timeIsUp(id);

    lifecycle.run();

    auction(id).body("status", is("ENDED")).body("outcome", is("SOLD")).body("currentPrice", is(205.00f))
        .body("minimumNextBid", nullValue());
    assertEquals(
        List.of("AuctionScheduled", "AuctionStarted", "BidPlaced", "BidPlaced", "AuctionEnded"), events(id));
    assertEquals(
        List.of("bor 205.00 2"),
        column(
            "select concat_ws(' ', payload->>'winnerId', payload->>'finalPrice', payload->>'bidCount')"
                + " from tenant_avto.auction_events where type = 'AuctionEnded'"));
    bid(id, "ana", 900).statusCode(409).body("code", is("AUCTION_NOT_ACTIVE"));
    lifecycle.run();
    assertEquals(5, events(id).size());
  }

  @Test
  void unsoldItemCanBeAuctionedAgain() throws SQLException {
    UUID item = UUID.randomUUID();
    String noBids = schedule(item, null, null);
    timeIsUp(noBids);
    lifecycle.run();
    auction(noBids).body("outcome", is("NO_BIDS"));

    String belowReserve = schedule(item, 500, null);
    bid(belowReserve, "ana", 499).statusCode(200);
    timeIsUp(belowReserve);
    lifecycle.run();

    auction(belowReserve).body("status", is("ENDED")).body("outcome", is("RESERVE_NOT_MET"));
    assertEquals(
        List.of("0"),
        column("select count(payload->>'winnerId') from tenant_avto.auction_events where type = 'AuctionEnded'"));
    schedule(item, null, null);
  }

  /** The fake catalog still answers APPROVED, as the real one does until the event reaches it. */
  @Test
  void soldItemIsNeverAuctionedAgain() throws SQLException {
    UUID item = UUID.randomUUID();
    String id = schedule(item, null, null);
    bid(id, "ana", 200).statusCode(200);
    timeIsUp(id);
    lifecycle.run();

    trySchedule(item, null, null).statusCode(409).body("code", is("ITEM_NOT_APPROVED"));
  }

  @Test
  void aBrokenAuctionDoesNotHoldUpTheOthers() throws SQLException {
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement()) {
      // Due the longest, and without any events.
      statement.execute(
          "insert into tenant_avto.open_auctions (item_id, auction_id, created_at, due_at)"
              + " values (gen_random_uuid(), gen_random_uuid(), now(), now() - interval '1 day')");
    }
    String id = schedule(UUID.randomUUID(), null, null);
    timeIsUp(id);

    lifecycle.run();

    auction(id).body("status", is("ENDED"));
  }

  @Test
  void anAuctionExtendedByALateBidIsNotEnded() throws SQLException {
    String id = schedule(UUID.randomUUID(), null, null);
    lifecycle.run();
    AuctionTimes.set(dataSource, id, "endsAt", Instant.now().plusSeconds(30));
    bid(id, "ana", 200).statusCode(200); // moves the end to 2 minutes from now
    AuctionTimes.makeDue(dataSource, id);

    lifecycle.run();

    auction(id).body("status", is("ACTIVE"));
    assertEquals(
        List.of("t"),
        column("select due_at > now() + interval '1 minute' from tenant_avto.open_auctions"),
        "looked at again at the new end");
  }

  @Test
  void twoReplicasEndAnAuctionOnce() throws SQLException {
    String id = schedule(UUID.randomUUID(), null, null);
    timeIsUp(id);

    CompletableFuture.allOf(
            CompletableFuture.runAsync(lifecycle::run), CompletableFuture.runAsync(lifecycle::run))
        .join();

    assertEquals(List.of("AuctionScheduled", "AuctionStarted", "AuctionEnded"), events(id));
  }
}
