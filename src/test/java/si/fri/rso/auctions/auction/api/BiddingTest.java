package si.fri.rso.auctions.auction.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import si.fri.rso.auctions.auction.clients.catalog.FakeCatalog;
import si.fri.rso.auctions.auction.rules.RulesRegistry;
import si.fri.rso.auctions.auction.security.Roles;
import si.fri.rso.auctions.auction.support.AuctionSummaryRows;
import si.fri.rso.auctions.auction.support.RulesFiles;
import si.fri.rso.auctions.auction.support.TestTokens;
import si.fri.rso.auctions.auction.tenancy.TenantRequestFilter;

/** Bidding through the API, on a real database; the rules themselves are covered by AuctionTest. */
@QuarkusTest
class BiddingTest {

  private static final String AUCTIONS = "/api/v1/auctions";

  @Inject FakeCatalog catalog;
  @Inject AgroalDataSource dataSource;
  @Inject RulesRegistry rules;

  @BeforeEach
  @AfterEach
  void reset() throws SQLException {
    catalog.reset();
    RulesFiles.remove(rules);
    AuctionSummaryRows.deleteAll(dataSource, "avto", "tech");
  }

  private static RequestSpecification as(TestTokens token) {
    return given()
        .header(TenantRequestFilter.TENANT_HEADER, "avto")
        .auth()
        .oauth2(token.sign())
        .contentType(ContentType.JSON);
  }

  private static TestTokens bidder(String id) {
    return TestTokens.user().subject(id).roles(Roles.BIDDER);
  }

  private static RequestSpecification anyone() {
    return given().header(TenantRequestFilter.TENANT_HEADER, "avto");
  }

  private static String schedule(Object startingPrice, Object reservePrice, Instant startsAt) {
    Map<String, Object> body = new HashMap<>();
    body.put("itemId", UUID.randomUUID());
    body.put("startingPrice", startingPrice);
    body.put("reservePrice", reservePrice);
    body.put("startsAt", startsAt == null ? null : startsAt.toString());
    body.put("endsAt", Instant.now().plus(Duration.ofDays(3)).toString());
    return as(TestTokens.user().subject("seller-1").roles(Roles.SELLER))
        .body(body)
        .post(AUCTIONS)
        .then()
        .statusCode(201)
        .extract()
        .path("id");
  }

  private static Response bid(String auctionId, String bidder, Object maxAmount) {
    return as(bidder(bidder)).body(Map.of("maxAmount", maxAmount)).post(AUCTIONS + "/" + auctionId + "/bids");
  }

  private long query(String sql) throws SQLException {
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement();
        ResultSet rows = statement.executeQuery(sql)) {
      rows.next();
      return rows.getLong(1);
    }
  }

  /** Moves the planned end of an auction, in its event: the aggregate reads nothing else. */
  private void endAt(String auctionId, Instant end) throws SQLException {
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement()) {
      statement.execute(
          "update tenant_avto.auction_events set payload = jsonb_set(payload, '{endsAt}', to_jsonb('"
              + end
              + "'::text)) where stream_id = '"
              + auctionId
              + "'");
    }
  }

  @Test
  void bidsMoveThePriceTheLeaderAndTheHistory() {
    String id = schedule(1500, 2000, null);
    anyone().get(AUCTIONS + "/" + id).then()
        .body("minimumNextBid", is(1500.00f)).body("bidCount", is(0)).body("reserve", is("NOT_MET"));

    bid(id, "ana", 1800).then().statusCode(200)
        .body("leading", is(true))
        .body("maxAmount", is(1800.00f))
        .body("currentPrice", is(1500.00f))
        .body("minimumNextBid", is(1510.00f))
        .body("bidCount", is(1))
        .body("reserve", is("NOT_MET"));
    bid(id, "bor", 1700).then().statusCode(200)
        .body("leading", is(false))
        .body("currentPrice", is(1710.00f))
        .body("$", not(org.hamcrest.Matchers.hasKey("leaderId")));
    bid(id, "bor", 2500).then().statusCode(200)
        .body("leading", is(true)).body("currentPrice", is(2000.00f)).body("reserve", is("MET"));

    anyone().get(AUCTIONS + "/" + id).then().statusCode(200)
        .body("currentPrice", is(2000.00f))
        .body("minimumNextBid", is(2010.00f))
        .body("bidCount", is(3))
        .body("reserve", is("MET"))
        .body("status", is("ACTIVE"));
    Response history = anyone().get(AUCTIONS + "/" + id + "/bids");
    history.then().statusCode(200)
        .body("bidder", is(List.of(2, 2, 1)))
        .body("amount", is(List.of(2000.00f, 1700.00f, 1500.00f)))
        .body("price", is(List.of(2000.00f, 1710.00f, 1500.00f)))
        .body("leading", is(List.of(true, false, true)));
    assertTrue(!history.asString().contains("ana") && !history.asString().contains("2500"), history.asString());
  }

  @Test
  void raisingOnesOwnMaximumIsSeenOnlyByOneself() {
    String id = schedule(100, null, null);
    bid(id, "ana", 200).then().statusCode(200);

    bid(id, "ana", 300).then().statusCode(200).body("bidCount", is(1)).body("currentPrice", is(100.00f));

    anyone().get(AUCTIONS + "/" + id + "/bids").then().body("$", hasSize(1));
    as(bidder("ana")).get("/api/v1/my-bids").then().statusCode(200)
        .body("$", hasSize(1))
        .body("[0].auction.id", is(id))
        .body("[0].bidder", is(1))
        .body("[0].maxAmount", is(300.00f))
        .body("[0].leading", is(true));
  }

  @Test
  void everyoneSeesOnlyTheirOwnBids() {
    String first = schedule(100, null, null);
    String second = schedule(100, null, null);
    bid(first, "ana", 200).then().statusCode(200);
    bid(second, "ana", 200).then().statusCode(200);
    bid(first, "bor", 400).then().statusCode(200);

    as(bidder("ana")).get("/api/v1/my-bids").then()
        .body("auction.id", is(List.of(second, first)))
        .body("leading", is(List.of(true, false)))
        .body("maxAmount", everyItem(is(200.00f)));
    as(bidder("ana")).queryParam("auctionId", first).get("/api/v1/my-bids").then()
        .body("auction.id", is(List.of(first)));
    as(bidder("cene")).queryParam("auctionId", first).get("/api/v1/my-bids").then().statusCode(200)
        .body("$", empty());
    anyone().get("/api/v1/my-bids").then().statusCode(401);
    as(TestTokens.user().roles(Roles.SELLER)).get("/api/v1/my-bids").then().statusCode(403);
  }

  @Test
  void refusesBidsThatBreakTheRules() throws SQLException {
    String id = schedule(100, null, null);
    bid(id, "ana", 99.99).then().statusCode(409).body("code", is("BID_TOO_LOW"))
        .body("message", containsString("100.00"));
    bid(id, "seller-1", 200).then().statusCode(403).body("code", is("OWN_AUCTION"));
    bid(id, "ana", 200.001).then().statusCode(400).body("code", is("VALIDATION_FAILED"));
    as(bidder("ana")).body("{}").post(AUCTIONS + "/" + id + "/bids").then().statusCode(400);
    as(TestTokens.user().roles(Roles.SELLER)).body(Map.of("maxAmount", 200)).post(AUCTIONS + "/" + id + "/bids")
        .then().statusCode(403);
    anyone().contentType(ContentType.JSON).body(Map.of("maxAmount", 200)).post(AUCTIONS + "/" + id + "/bids")
        .then().statusCode(401);
    bid(UUID.randomUUID().toString(), "ana", 200).then().statusCode(404).body("code", is("AUCTION_NOT_FOUND"));
    anyone().get(AUCTIONS + "/" + UUID.randomUUID() + "/bids").then().statusCode(404);
    given().header(TenantRequestFilter.TENANT_HEADER, "tech").get(AUCTIONS + "/" + id + "/bids")
        .then().statusCode(404);

    String later = schedule(100, null, Instant.now().plus(Duration.ofDays(1)));
    bid(later, "ana", 200).then().statusCode(409).body("code", is("AUCTION_NOT_ACTIVE"));
    endAt(id, Instant.now().minusSeconds(1));
    bid(id, "ana", 200).then().statusCode(409).body("code", is("AUCTION_NOT_ACTIVE"));

    assertEquals(0, query("select count(*) from tenant_avto.auction_events where type = 'BidPlaced'"));
  }

  @Test
  void theNextBidFollowsTheRulesAsTheyAreNow() throws SQLException {
    String id = schedule(100, null, null);
    bid(id, "ana", 200).then().statusCode(200).body("minimumNextBid", is(105.00f));

    RulesFiles.write(
        rules, "tenants:\n  avto:\n    softClose: 10m\n    bidIncrements: [{from: 0, step: 50}]\n");

    anyone().get(AUCTIONS + "/" + id).then().body("minimumNextBid", is(150.00f));
    bid(id, "bor", 149).then().statusCode(409).body("code", is("BID_TOO_LOW"));
    endAt(id, Instant.now().plus(Duration.ofMinutes(5)));
    Response late = bid(id, "bor", 150);
    late.then().statusCode(200).body("currentPrice", is(200.00f));
    Instant end = Instant.parse(late.path("endsAt"));
    assertTrue(end.isAfter(Instant.now().plus(Duration.ofMinutes(9))), "extended by the soft close: " + end);
    anyone().get(AUCTIONS + "/" + id).then().body("endsAt", is(late.<String>path("endsAt")));
  }

  @Test
  void concurrentBidsAreAllJudgedOnTheCurrentPrice() throws SQLException {
    String id = schedule(100, null, null);

    List<Integer> answers =
        IntStream.rangeClosed(1, 8)
            .mapToObj(i -> CompletableFuture.supplyAsync(() -> bid(id, "bidder-" + i, 1000 + 100 * i).statusCode()))
            .toList()
            .stream()
            .map(CompletableFuture::join)
            .toList();

    long accepted = answers.stream().filter(status -> status == 200).count();
    assertTrue(answers.stream().allMatch(status -> status == 200 || status == 409), answers.toString());
    assertEquals(
        accepted, query("select count(*) from tenant_avto.auction_events where type = 'BidPlaced'"),
        "every accepted bid is one event, no other left a trace");
    assertEquals(accepted + 1, query("select max(version) from tenant_avto.auction_events"));
    assertEquals(accepted, query("select bid_count from tenant_avto.auction_summaries"));
    assertEquals(accepted, query("select max(bidder_number) from tenant_avto.auction_bidders"));
    // The highest accepted maximum leads, one step above the second highest.
    assertEquals(
        1,
        query(
            "select count(*) from tenant_avto.auction_summaries s join (select bidder_id from"
                + " tenant_avto.auction_bidders order by max_amount desc limit 1) b on b.bidder_id = s.leader_id"));
  }

  @Test
  void endedAuctionHasNoNextBid() throws SQLException {
    UUID id = AuctionSummaryRows.insert(dataSource, "avto", "Golf", "ENDED", Instant.now().minusSeconds(60));

    anyone().get(AUCTIONS + "/" + id).then().statusCode(200).body("minimumNextBid", nullValue());
  }
}
