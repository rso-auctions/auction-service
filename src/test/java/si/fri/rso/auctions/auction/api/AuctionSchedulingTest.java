package si.fri.rso.auctions.auction.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.grpc.Status;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import si.fri.rso.auctions.auction.clients.catalog.FakeCatalog;
import si.fri.rso.auctions.auction.rules.RulesRegistry;
import si.fri.rso.auctions.auction.security.Roles;
import si.fri.rso.auctions.auction.support.AuctionSummaryRows;
import si.fri.rso.auctions.auction.support.RulesFiles;
import si.fri.rso.auctions.auction.support.TestTokens;
import si.fri.rso.auctions.auction.tenancy.TenantRegistry;
import si.fri.rso.auctions.auction.tenancy.TenantRequestFilter;
import si.fri.rso.auctions.contracts.catalog.v1.GetItemForAuctionResponse;
import si.fri.rso.auctions.contracts.catalog.v1.ItemForAuction;
import si.fri.rso.auctions.contracts.catalog.v1.ItemStatus;

@QuarkusTest
class AuctionSchedulingTest {

  private static final String SELLER = "seller-1"; // the seller of FakeCatalog's items

  @Inject FakeCatalog catalog;
  @Inject CircuitBreakerMaintenance circuitBreakers;
  @Inject AgroalDataSource dataSource;
  @Inject RulesRegistry rules;

  @BeforeEach
  void reset() throws SQLException {
    catalog.reset();
    circuitBreakers.resetAll();
    deleteAuctions();
  }

  /** Also after each test: other test classes expect empty tenants and the configured rules. */
  @AfterEach
  void deleteAuctions() throws SQLException {
    RulesFiles.remove(rules);
    AuctionSummaryRows.deleteAll(dataSource, "avto", "tech");
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement()) {
      for (String tenant : new String[] {"avto", "tech"}) {
        statement.execute("delete from " + TenantRegistry.schemaFor(tenant) + ".auction_events");
        statement.execute("delete from " + TenantRegistry.schemaFor(tenant) + ".open_auctions");
      }
    }
  }

  private static RequestSpecification as(String tenant, TestTokens token) {
    return given()
        .header(TenantRequestFilter.TENANT_HEADER, tenant)
        .auth()
        .oauth2(token.sign())
        .contentType(ContentType.JSON);
  }

  private static TestTokens seller() {
    return TestTokens.user().subject(SELLER).roles(Roles.SELLER);
  }

  private static Map<String, Object> terms(UUID itemId) {
    Map<String, Object> body = new HashMap<>();
    body.put("itemId", itemId);
    body.put("startingPrice", 1500);
    body.put("endsAt", Instant.now().plus(Duration.ofDays(3)).toString());
    return body;
  }

  private static Response schedule(Map<String, Object> body) {
    return as("avto", seller()).body(body).post("/api/v1/auctions");
  }

  private static GetItemForAuctionResponse item(String itemId, String seller, ItemStatus status) {
    return GetItemForAuctionResponse.newBuilder()
        .setItem(
            ItemForAuction.newBuilder()
                .setItemId(itemId)
                .setSellerId(seller)
                .setTitle("Golf")
                .setCategoryCode("VEHICLES")
                .setStatus(status))
        .build();
  }

  private void catalogAnswers(String seller, ItemStatus status) {
    catalog.alwaysAnswer(
        request -> io.smallrye.mutiny.Uni.createFrom().item(item(request.getItemId(), seller, status)));
  }

  private long count(String tenant, String table) throws SQLException {
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement();
        ResultSet rows =
            statement.executeQuery("select count(*) from " + TenantRegistry.schemaFor(tenant) + "." + table)) {
      rows.next();
      return rows.getLong(1);
    }
  }

  @Test
  void schedulesAuctionThatStartsNow() throws SQLException {
    UUID itemId = UUID.randomUUID();

    Response response = schedule(terms(itemId));

    response
        .then()
        .statusCode(201)
        .body("itemId", is(itemId.toString()))
        .body("title", is("Golf"))
        .body("status", is("ACTIVE"))
        .body("currentPrice", is(1500.00f))
        .body("currency", is("EUR"));
    String id = response.path("id");
    assertTrue(response.header("Location").endsWith("/auction/api/v1/auctions/" + id));
    assertEquals("avto", catalog.lastTenant());
    assertEquals(1, count("avto", "open_auctions"));

    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement();
        ResultSet rows =
            statement.executeQuery(
                "select stream_id, version, type, schema_version, payload->>'tenantId',"
                    + " payload->>'sellerId', payload->>'startingPrice' from tenant_avto.auction_events")) {
      assertTrue(rows.next());
      assertEquals(id, rows.getString(1));
      assertEquals(1, rows.getInt(2));
      assertEquals("AuctionScheduled", rows.getString(3));
      assertEquals(1, rows.getInt(4));
      assertEquals("avto", rows.getString(5));
      assertEquals(SELLER, rows.getString(6));
      assertEquals("1500.00", rows.getString(7));
    }

    given()
        .header(TenantRequestFilter.TENANT_HEADER, "avto")
        .get("/api/v1/auctions/" + id)
        .then()
        .statusCode(200)
        .body("status", is("ACTIVE"));
  }

  @Test
  void storesPricesWithTwoDecimals() throws SQLException {
    Map<String, Object> body = terms(UUID.randomUUID());
    body.put("startingPrice", new java.math.BigDecimal("1.5E+3"));
    body.put("reservePrice", new java.math.BigDecimal("2000.0"));

    schedule(body).then().statusCode(201).body("currentPrice", is(1500.00f));

    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement();
        ResultSet rows =
            statement.executeQuery(
                "select payload->>'startingPrice', payload->>'reservePrice' from tenant_avto.auction_events")) {
      assertTrue(rows.next());
      assertEquals("1500.00", rows.getString(1));
      assertEquals("2000.00", rows.getString(2));
    }
  }

  @Test
  void countsDurationFromTheRequestedStart() {
    Instant start = Instant.now().minus(Duration.ofMinutes(2));
    Map<String, Object> body = terms(UUID.randomUUID());
    body.put("startsAt", start.toString());
    body.put("endsAt", start.plus(Duration.ofHours(1)).toString());

    schedule(body).then().statusCode(201).body("status", is("ACTIVE"));
  }

  @Test
  void followsTheTenantsRulesAsTheyChange() {
    Map<String, Object> threeDays = terms(UUID.randomUUID());
    RulesFiles.write(rules, "tenants:\n  avto:\n    maxDuration: 2d\n");

    schedule(threeDays)
        .then()
        .statusCode(400)
        .body("code", is("VALIDATION_FAILED"))
        .body("message", containsString("1 hour to 2 days"));
    assertEquals(0, catalog.calls());

    RulesFiles.write(rules, "tenants:\n  tech:\n    maxDuration: 2d\n");
    catalogAnswers(SELLER, ItemStatus.ITEM_STATUS_APPROVED);
    schedule(threeDays).then().statusCode(201);
  }

  @Test
  void schedulingTurnedOffAnswers409() {
    catalogAnswers(SELLER, ItemStatus.ITEM_STATUS_APPROVED);
    RulesFiles.write(rules, "tenants:\n  avto:\n    scheduling: false\n");

    schedule(terms(UUID.randomUUID()))
        .then()
        .statusCode(409)
        .header("Retry-After", (String) null)
        .body("code", is("SCHEDULING_DISABLED"));
    assertEquals(0, catalog.calls());

    RulesFiles.write(rules, "tenants:\n  avto:\n    scheduling: true\n");
    schedule(terms(UUID.randomUUID())).then().statusCode(201);
  }

  @Test
  void rulesEndpointShowsTheRulesInForce() {
    given()
        .header(TenantRequestFilter.TENANT_HEADER, "avto")
        .get("/api/v1/rules")
        .then()
        .statusCode(200)
        .body("currency", is("EUR"))
        .body("minDuration", is("PT1H"))
        .body("maxDuration", is("PT336H"))
        .body("schedulingEnabled", is(true))
        .body("bidIncrements[1].from", is(100))
        .body("bidIncrements[1].step", is(5))
        .body("version", is("built-in"));

    RulesFiles.write(rules, "tenants:\n  tech:\n    maxDuration: 7d\n    scheduling: false\n");

    given()
        .header(TenantRequestFilter.TENANT_HEADER, "tech")
        .get("/api/v1/rules")
        .then()
        .statusCode(200)
        .body("maxDuration", is("PT168H"))
        .body("schedulingEnabled", is(false))
        .body("version", is(rules.version()));
    given().get("/api/v1/rules").then().statusCode(400).body("code", is("TENANT_MISSING"));
  }

  @Test
  void schedulesAuctionForLater() {
    Map<String, Object> body = terms(UUID.randomUUID());
    body.put("startsAt", Instant.now().plus(Duration.ofDays(1)).toString());

    schedule(body).then().statusCode(201).body("status", is("SCHEDULED"));
  }

  @Test
  void refusesSecondAuctionOfSameItem() {
    UUID itemId = UUID.randomUUID();
    schedule(terms(itemId)).then().statusCode(201);

    schedule(terms(itemId)).then().statusCode(409).body("code", is("ITEM_ALREADY_IN_AUCTION"));
  }

  @Test
  void onlyOneOfTwoConcurrentRequestsWins() {
    UUID itemId = UUID.randomUUID();
    // Both requests pass the catalog check before either writes.
    catalog.alwaysAnswer(FakeCatalog.slow(Duration.ofMillis(150)));

    CompletableFuture<Integer> first = CompletableFuture.supplyAsync(() -> schedule(terms(itemId)).statusCode());
    CompletableFuture<Integer> second = CompletableFuture.supplyAsync(() -> schedule(terms(itemId)).statusCode());

    assertEquals(
        java.util.Set.of(201, 409), java.util.Set.of(first.join(), second.join()), "one created, one refused");
  }

  @Test
  void refusesAnotherSellersItem() throws SQLException {
    catalogAnswers("seller-2", ItemStatus.ITEM_STATUS_APPROVED);

    schedule(terms(UUID.randomUUID())).then().statusCode(403).body("code", is("NOT_ITEM_OWNER"));
    assertEquals(0, count("avto", "auction_events"));
  }

  @Test
  void refusesItemThatIsNotApproved() {
    for (ItemStatus status :
        new ItemStatus[] {
          ItemStatus.ITEM_STATUS_DRAFT,
          ItemStatus.ITEM_STATUS_PENDING_REVIEW,
          ItemStatus.ITEM_STATUS_REJECTED,
          ItemStatus.ITEM_STATUS_SOLD
        }) {
      catalogAnswers(SELLER, status);
      schedule(terms(UUID.randomUUID())).then().statusCode(409).body("code", is("ITEM_NOT_APPROVED"));
    }
    catalogAnswers(SELLER, ItemStatus.ITEM_STATUS_IN_AUCTION);
    schedule(terms(UUID.randomUUID())).then().statusCode(409).body("code", is("ITEM_ALREADY_IN_AUCTION"));
  }

  @Test
  void unknownItemIsNotFound() {
    catalog.alwaysAnswer(FakeCatalog.fail(Status.NOT_FOUND));

    schedule(terms(UUID.randomUUID())).then().statusCode(404).body("code", is("ITEM_NOT_FOUND"));
  }

  @Test
  void catalogDownGivesServiceUnavailableAndWritesNothing() throws SQLException {
    catalog.alwaysAnswer(FakeCatalog.fail(Status.UNAVAILABLE));

    schedule(terms(UUID.randomUUID()))
        .then()
        .statusCode(503)
        .header("Retry-After", is("10"))
        .body("code", is("CATALOG_UNAVAILABLE"))
        .body("message", not(containsString("UNAVAILABLE")));
    assertEquals(3, catalog.calls(), "one call and two retries");
    assertEquals(0, count("avto", "auction_events"));
    assertEquals(0, count("avto", "open_auctions"));
  }

  @Test
  void openCircuitFailsFastWithoutCallingCatalog() {
    catalog.alwaysAnswer(FakeCatalog.fail(Status.UNAVAILABLE));
    // 4 requests × 3 attempts: more than the 10 the circuit breaker looks at, all failed.
    for (int i = 0; i < 4; i++) {
      schedule(terms(UUID.randomUUID())).then().statusCode(503);
    }
    int callsBefore = catalog.calls();

    schedule(terms(UUID.randomUUID())).then().statusCode(503).body("code", is("CATALOG_UNAVAILABLE"));
    assertEquals(callsBefore, catalog.calls(), "the open circuit does not call catalog-service");
  }

  @Test
  void validatesTermsBeforeCallingCatalog() {
    Map<String, Object> noItem = terms(UUID.randomUUID());
    noItem.remove("itemId");
    schedule(noItem).then().statusCode(400).body("code", is("VALIDATION_FAILED"))
        .body("message", containsString("itemId"));

    Map<String, Object> free = terms(UUID.randomUUID());
    free.put("startingPrice", 0);
    schedule(free).then().statusCode(400).body("message", containsString("startingPrice"));

    Map<String, Object> zeros = terms(UUID.randomUUID());
    zeros.put("startingPrice", new java.math.BigDecimal("1500.000"));
    schedule(zeros).then().statusCode(400).body("message", containsString("startingPrice"));

    Map<String, Object> cents = terms(UUID.randomUUID());
    cents.put("startingPrice", 10.005);
    schedule(cents).then().statusCode(400).body("message", containsString("startingPrice"));

    Map<String, Object> shortOne = terms(UUID.randomUUID());
    shortOne.put("endsAt", Instant.now().plus(Duration.ofMinutes(30)).toString());
    schedule(shortOne).then().statusCode(400).body("message", containsString("endsAt"));

    Map<String, Object> longOne = terms(UUID.randomUUID());
    longOne.put("endsAt", Instant.now().plus(Duration.ofDays(15)).toString());
    schedule(longOne).then().statusCode(400).body("message", containsString("endsAt"));

    Map<String, Object> past = terms(UUID.randomUUID());
    past.put("startsAt", Instant.now().minus(Duration.ofHours(1)).toString());
    schedule(past).then().statusCode(400).body("message", containsString("startsAt"));

    Map<String, Object> lowReserve = terms(UUID.randomUUID());
    lowReserve.put("reservePrice", 1000);
    schedule(lowReserve).then().statusCode(400).body("message", containsString("reservePrice"));

    as("avto", seller()).body("{").post("/api/v1/auctions").then().statusCode(400)
        .body("code", is("MALFORMED_REQUEST"));

    assertEquals(0, catalog.calls());
  }

  @Test
  void needsSellerOfThisTenant() {
    Map<String, Object> body = terms(UUID.randomUUID());
    given()
        .header(TenantRequestFilter.TENANT_HEADER, "avto")
        .contentType(ContentType.JSON)
        .body(body)
        .post("/api/v1/auctions")
        .then()
        .statusCode(401);
    as("avto", TestTokens.user().subject(SELLER).roles(Roles.BIDDER)).body(body).post("/api/v1/auctions")
        .then().statusCode(403);
    as("tech", seller()).body(body).post("/api/v1/auctions").then().statusCode(403)
        .body("code", is("TENANT_MISMATCH"));
    assertEquals(0, catalog.calls());
  }

  @Test
  void auctionsStayInTheirTenant() {
    String id = schedule(terms(UUID.randomUUID())).then().statusCode(201).extract().path("id");

    given().header(TenantRequestFilter.TENANT_HEADER, "tech").get("/api/v1/auctions/" + id)
        .then().statusCode(404).body("code", is("AUCTION_NOT_FOUND"));
    given().header(TenantRequestFilter.TENANT_HEADER, "avto").get("/api/v1/auctions")
        .then().statusCode(200).body("id", hasItem(id));
    given().header(TenantRequestFilter.TENANT_HEADER, "tech").get("/api/v1/auctions")
        .then().statusCode(200).body("id", not(hasItem(id)));
  }

  @Test
  void unknownAuctionIsNotFound() {
    given().header(TenantRequestFilter.TENANT_HEADER, "avto").get("/api/v1/auctions/" + UUID.randomUUID())
        .then().statusCode(404).body("code", is("AUCTION_NOT_FOUND"));
    given().header(TenantRequestFilter.TENANT_HEADER, "avto").get("/api/v1/auctions/not-a-uuid")
        .then().statusCode(404).body("code", is("NOT_FOUND"));
  }

  @Test
  void openApiDeclaresBearerOnScheduling() {
    given().get("/q/openapi?format=json").then().statusCode(200)
        .body("paths.'/auction/api/v1/auctions'.post.security[0]", org.hamcrest.Matchers.hasKey("bearer"))
        .body("paths.'/auction/api/v1/auctions'.post.responses.'503'.description", containsString("CATALOG"));
  }

}
