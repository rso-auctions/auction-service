package si.fri.rso.auctions.auction.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.config.JsonConfig;
import io.restassured.config.RestAssuredConfig;
import io.restassured.path.json.config.JsonPathConfig;
import io.restassured.response.ValidatableResponse;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import si.fri.rso.auctions.auction.support.AuctionSummaryRows;
import si.fri.rso.auctions.auction.tenancy.TenantRequestFilter;

@QuarkusTest
class AuctionResourceTest {

  /** Reads JSON numbers as BigDecimal, so money is compared exactly. */
  private static final RestAssuredConfig BIG_DECIMALS =
      RestAssuredConfig.config()
          .jsonConfig(JsonConfig.jsonConfig().numberReturnType(JsonPathConfig.NumberReturnType.BIG_DECIMAL));

  @Inject AgroalDataSource dataSource;

  @AfterEach
  void cleanUp() throws SQLException {
    AuctionSummaryRows.deleteAll(dataSource, "avto", "tech");
  }

  @Test
  void returnsAnEmptyPageWithoutAuctions() {
    given()
        .header(TenantRequestFilter.TENANT_HEADER, "avto")
        .when()
        .get("/api/v1/auctions")
        .then()
        .statusCode(200)
        .body("items", hasSize(0)).body("totalPages", is(0)).body("hasNext", is(false));
  }

  @Test
  void returnsAllFieldsOfAnAuction() throws SQLException {
    Instant endsAt = Instant.parse("2026-12-24T18:00:00Z");
    UUID id = AuctionSummaryRows.insert(dataSource, "avto", "Golf", "ACTIVE", endsAt);

    given()
        .config(BIG_DECIMALS)
        .header(TenantRequestFilter.TENANT_HEADER, "avto")
        .when()
        .get("/api/v1/auctions")
        .then()
        .statusCode(200)
        .body("items[0].id", is(id.toString()))
        .body("items[0].title", is("Golf"))
        .body("items[0].status", is("ACTIVE"))
        .body("items[0].currentPrice", is(new BigDecimal("4500.50")))
        .body("items[0].currency", is("EUR"))
        .body("items[0].endsAt", is("2026-12-24T18:00:00Z"));
  }

  @Test
  void listsActiveFirstThenScheduledThenTheLatestEnded() throws SQLException {
    Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    AuctionSummaryRows.insert(dataSource, "avto", "Ended long ago", "ENDED", now.minus(30, ChronoUnit.DAYS));
    AuctionSummaryRows.insert(dataSource, "avto", "Ended lately", "ENDED", now.minus(1, ChronoUnit.DAYS));
    AuctionSummaryRows.insert(dataSource, "avto", "Scheduled", "SCHEDULED", now.plus(5, ChronoUnit.DAYS));
    AuctionSummaryRows.insert(dataSource, "avto", "Active later", "ACTIVE", now.plus(2, ChronoUnit.DAYS));
    AuctionSummaryRows.insert(dataSource, "avto", "Active sooner", "ACTIVE", now.plus(1, ChronoUnit.DAYS));

    given()
        .header(TenantRequestFilter.TENANT_HEADER, "avto")
        .when()
        .get("/api/v1/auctions")
        .then()
        .statusCode(200)
        .body(
            "items.title",
            contains("Active sooner", "Active later", "Scheduled", "Ended lately", "Ended long ago"));
  }

  @Test
  void returnsOnePageOfTheAuctionsAsked() throws SQLException {
    Instant now = Instant.now();
    for (int i = 1; i <= 5; i++) {
      AuctionSummaryRows.insert(dataSource, "avto", "Active " + i, "ACTIVE", now.plus(i, ChronoUnit.DAYS));
    }
    AuctionSummaryRows.insert(dataSource, "avto", "Ended", "ENDED", now.minus(1, ChronoUnit.DAYS));

    page("status=ACTIVE&page=0&size=2").body("items.title", contains("Active 1", "Active 2"))
        .body("totalCount", is(5)).body("totalPages", is(3)).body("hasNext", is(true));
    String itemId =
        page("status=ACTIVE&page=2&size=2").body("items.title", contains("Active 5")).body("hasNext", is(false))
            .extract().path("items[0].itemId");
    page("status=ACTIVE&page=3&size=2").body("items", hasSize(0)).body("totalCount", is(5));
    page("itemId=" + itemId).body("items.title", contains("Active 5")).body("size", is(20));
  }

  @Test
  void refusesPagesOutOfRange() {
    for (String query : new String[] {"page=-1", "size=0", "size=101"}) {
      given().header(TenantRequestFilter.TENANT_HEADER, "avto").get("/api/v1/auctions?" + query).then()
          .statusCode(400).body("code", is("VALIDATION_FAILED"));
    }
  }

  private static ValidatableResponse page(String query) {
    return given().header(TenantRequestFilter.TENANT_HEADER, "avto").get("/api/v1/auctions?" + query).then()
        .statusCode(200);
  }

  @Test
  void rejectsRequestWithoutTenant() {
    given()
        .when()
        .get("/api/v1/auctions")
        .then()
        .statusCode(400)
        .body("code", is("TENANT_MISSING"));
  }

  @Test
  void rejectsUnknownTenant() {
    given()
        .header(TenantRequestFilter.TENANT_HEADER, "unknown")
        .when()
        .get("/api/v1/auctions")
        .then()
        .statusCode(400)
        .body("code", is("TENANT_UNKNOWN"));
  }
}
