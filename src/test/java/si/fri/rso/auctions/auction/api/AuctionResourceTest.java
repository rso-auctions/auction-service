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
  void returnsEmptyListWithoutAuctions() {
    given()
        .header(TenantRequestFilter.TENANT_HEADER, "avto")
        .when()
        .get("/api/v1/auctions")
        .then()
        .statusCode(200)
        .body("$", hasSize(0));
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
        .body("[0].id", is(id.toString()))
        .body("[0].title", is("Golf"))
        .body("[0].status", is("ACTIVE"))
        .body("[0].currentPrice", is(new BigDecimal("4500.50")))
        .body("[0].currency", is("EUR"))
        .body("[0].endsAt", is("2026-12-24T18:00:00Z"));
  }

  @Test
  void listsActiveFirstThenScheduledThenEndedEachSoonestFirst() throws SQLException {
    Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    AuctionSummaryRows.insert(dataSource, "avto", "Ended long ago", "ENDED", now.minus(30, ChronoUnit.DAYS));
    AuctionSummaryRows.insert(dataSource, "avto", "Scheduled", "SCHEDULED", now.plus(5, ChronoUnit.DAYS));
    AuctionSummaryRows.insert(dataSource, "avto", "Active later", "ACTIVE", now.plus(2, ChronoUnit.DAYS));
    AuctionSummaryRows.insert(dataSource, "avto", "Active sooner", "ACTIVE", now.plus(1, ChronoUnit.DAYS));

    given()
        .header(TenantRequestFilter.TENANT_HEADER, "avto")
        .when()
        .get("/api/v1/auctions")
        .then()
        .statusCode(200)
        .body("title", contains("Active sooner", "Active later", "Scheduled", "Ended long ago"));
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
