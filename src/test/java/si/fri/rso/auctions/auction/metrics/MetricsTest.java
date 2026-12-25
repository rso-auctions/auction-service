package si.fri.rso.auctions.auction.metrics;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import si.fri.rso.auctions.auction.clients.catalog.FakeCatalog;
import si.fri.rso.auctions.auction.security.Roles;
import si.fri.rso.auctions.auction.support.AuctionSummaryRows;
import si.fri.rso.auctions.auction.support.TestTokens;
import si.fri.rso.auctions.auction.tenancy.TenantRequestFilter;

/** The names and tags the dashboards of the platform repository rely on. */
@QuarkusTest
class MetricsTest {

  @Inject StateMetrics stateMetrics;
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

  private static String metrics() {
    return given().get("/q/metrics").then().statusCode(200).extract().asString();
  }

  /** Value of the first sample that starts with the name and has all the given tags; 0 if there is none yet. */
  private static double sample(String name, String... tags) {
    return metrics()
        .lines()
        .filter(line -> line.startsWith(name + "{"))
        .filter(line -> Arrays.stream(tags).allMatch(line::contains))
        .mapToDouble(line -> Double.parseDouble(line.substring(line.lastIndexOf(' ') + 1)))
        .findFirst()
        .orElse(0);
  }

  @Test
  void countsBidsByOutcomeAndMeasuresTheReplay() {
    String id =
        as("seller-1", Roles.SELLER)
            .body(
                Map.of(
                    "itemId", UUID.randomUUID(),
                    "startingPrice", 100,
                    "endsAt", Instant.now().plus(Duration.ofDays(3)).toString()))
            .post("/api/v1/auctions")
            .then()
            .statusCode(201)
            .extract()
            .path("id");
    double accepted = sample("auction_bids_total", "tenant=\"avto\"", "outcome=\"accepted\"");
    double tooLow = sample("auction_bids_total", "tenant=\"avto\"", "outcome=\"too_low\"");
    double replays = sample("auction_replay_events_count", "tenant=\"avto\"");

    as("ana", Roles.BIDDER).body(Map.of("maxAmount", 200)).post("/api/v1/auctions/" + id + "/bids").then()
        .statusCode(200);
    as("bor", Roles.BIDDER).body(Map.of("maxAmount", 1)).post("/api/v1/auctions/" + id + "/bids").then()
        .statusCode(409);
    stateMetrics.refresh();

    assertEquals(accepted + 1, sample("auction_bids_total", "tenant=\"avto\"", "outcome=\"accepted\""));
    assertEquals(tooLow + 1, sample("auction_bids_total", "tenant=\"avto\"", "outcome=\"too_low\""));
    assertEquals(replays + 2, sample("auction_replay_events_count", "tenant=\"avto\""));
    assertTrue(sample("auction_replay_seconds_bucket", "le=\"0.25\"") > 0);
    assertEquals(1, sample("auction_active", "tenant=\"avto\""));
    assertEquals(2, sample("auction_events_unpublished", "tenant=\"avto\""));
    // The path template, not the auction's id; without the root path.
    String bids = "uri=\"/api/v1/auctions/{id}/bids\"";
    assertTrue(sample("http_server_requests_seconds_bucket", bids, "status=\"409\"", "le=\"0.25\"") > 0, metrics());
  }

  @Test
  void countersExistBeforeTheirFirstEvent() {
    assertTrue(metrics().contains("auction_bids_total{outcome=\"conflict\",tenant=\"tech\"}"), metrics());
    assertTrue(metrics().contains("auction_bid_conflicts_total{tenant=\"tech\"}"), metrics());
  }

  @Test
  void neitherLiveStreamsNorRawPathsBecomeRequestMetrics() {
    given().header(TenantRequestFilter.TENANT_HEADER, "avto").get("/api/v1/live/auctions/" + UUID.randomUUID())
        .then().statusCode(404);
    String id = UUID.randomUUID().toString();
    as("ana", Roles.BIDDER).put("/api/v1/auctions/" + id).then().statusCode(405);

    assertFalse(metrics().contains("/live/"), metrics());
    assertFalse(metrics().contains(id), metrics());
  }
}
