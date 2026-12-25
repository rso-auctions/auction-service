package si.fri.rso.auctions.auction.projections;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.ValidatableResponse;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import si.fri.rso.auctions.auction.clients.catalog.FakeCatalog;
import si.fri.rso.auctions.auction.lifecycle.AuctionLifecycle;
import si.fri.rso.auctions.auction.security.Roles;
import si.fri.rso.auctions.auction.support.AuctionSummaryRows;
import si.fri.rso.auctions.auction.support.AuctionTimes;
import si.fri.rso.auctions.auction.support.TestTokens;
import si.fri.rso.auctions.auction.tenancy.TenantRequestFilter;

/** The read models are lost or wrong; replaying the event log gives back exactly what the API showed before. */
@QuarkusTest
class ProjectionRebuildTest {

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

  private static String schedule(Object reservePrice) {
    return as("seller-1", Roles.SELLER)
        .body(
            Map.of(
                "itemId", UUID.randomUUID(),
                "startingPrice", 100,
                "reservePrice", reservePrice,
                "endsAt", Instant.now().plus(Duration.ofDays(3)).toString()))
        .post("/api/v1/auctions")
        .then()
        .statusCode(201)
        .extract()
        .path("id");
  }

  private static void bid(String auctionId, String bidder, int max) {
    as(bidder, Roles.BIDDER).body(Map.of("maxAmount", max)).post("/api/v1/auctions/" + auctionId + "/bids").then()
        .statusCode(200);
  }

  private static ValidatableResponse rebuild() {
    return as("admin-1", Roles.TENANT_ADMIN).post("/api/v1/admin/projections/rebuild").then();
  }

  /** Everything the query side answers about these auctions. */
  private static String shown(String... auctionIds) {
    StringBuilder all = new StringBuilder();
    all.append(as("ana", Roles.BIDDER).get("/api/v1/auctions").asString());
    all.append(as("ana", Roles.BIDDER).get("/api/v1/my-bids").asString());
    for (String id : auctionIds) {
      all.append(as("ana", Roles.BIDDER).get("/api/v1/auctions/" + id + "/bids").asString());
    }
    return all.toString();
  }

  private void execute(String sql) throws SQLException {
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement()) {
      statement.execute(sql);
    }
  }

  @Test
  void replayingTheLogRestoresLostAndWrongReadModels() throws SQLException {
    String running = schedule(150);
    bid(running, "ana", 200);
    bid(running, "bor", 180);
    bid(running, "ana", 400); // a leader's raise, not in the public history
    bid(running, "cene", 300);
    String live = shown(running);
    rebuild().statusCode(200);
    assertEquals(live, shown(running), "the replay gives what the live projection wrote");

    String sold = schedule(100);
    bid(sold, "bor", 250);
    AuctionTimes.set(dataSource, sold, "endsAt", Instant.now().minusSeconds(1));
    AuctionTimes.makeDue(dataSource, sold);
    lifecycle.run();
    // The end was moved behind the read model's back; the rebuilt one has it, so the comparison starts from there.
    rebuild().statusCode(200);
    String before = shown(running, sold);

    execute("delete from tenant_avto.auction_summaries where id = '" + sold + "'");
    execute("update tenant_avto.auction_summaries set current_price = 1, bid_count = 0 where id = '" + running + "'");
    execute("delete from tenant_avto.auction_bids");
    execute("delete from tenant_avto.auction_bidders");
    assertNotEquals(before, shown(running, sold));

    rebuild().statusCode(200).body("events", is(10)).body("auctions", is(2));

    assertEquals(before, shown(running, sold));
    bid(running, "dana", 500); // and new events go on from the replayed version
  }

  /** Bids placed while the read models are being rebuilt wait for it and are not missing from them afterwards. */
  @Test
  void bidsDuringARebuildAreNotLost() {
    String id = schedule(100);
    List<CompletableFuture<Void>> work = new ArrayList<>();
    for (int i = 1; i <= 5; i++) {
      int bidder = i;
      work.add(CompletableFuture.runAsync(() -> bid(id, "bidder-" + bidder, 1000 * bidder * bidder)));
      work.add(CompletableFuture.runAsync(() -> rebuild().statusCode(200)));
    }
    // A lower maximum may lose against a higher one and be refused; whoever got through must be in the read models.
    CompletableFuture.allOf(work.toArray(CompletableFuture[]::new)).exceptionally(e -> null).join();

    String live = shown(id);
    rebuild().statusCode(200);
    assertEquals(live, shown(id));
  }

  @Test
  void aLogThatCannotBeReplayedLeavesTheReadModelsAsTheyWere() throws SQLException {
    String id = schedule(150);
    bid(id, "ana", 200);
    String before = shown(id);
    execute("update tenant_avto.auction_events set schema_version = 99 where type = 'BidPlaced'");

    rebuild().statusCode(500);

    assertEquals(before, shown(id));
  }

  @Test
  void onlyTheTenantsAdministratorMayRebuild() {
    given().header(TenantRequestFilter.TENANT_HEADER, "avto").post("/api/v1/admin/projections/rebuild").then()
        .statusCode(401);
    as("seller-1", Roles.SELLER).post("/api/v1/admin/projections/rebuild").then().statusCode(403);
    given()
        .header(TenantRequestFilter.TENANT_HEADER, "tech")
        .auth()
        .oauth2(TestTokens.user().subject("admin-1").roles(Roles.TENANT_ADMIN).sign())
        .post("/api/v1/admin/projections/rebuild")
        .then()
        .statusCode(403)
        .body("code", is("TENANT_MISMATCH"));
  }
}
