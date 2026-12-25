package si.fri.rso.auctions.auction.tenancy;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import si.fri.rso.auctions.auction.support.AuctionSummaryRows;

/** A row written into one tenant's schema is visible to that tenant only. */
@QuarkusTest
class TenantIsolationTest {

  @Inject AgroalDataSource dataSource;

  @BeforeEach
  @AfterEach
  void cleanUp() throws SQLException {
    AuctionSummaryRows.deleteAll(dataSource, "avto", "tech");
  }

  @Test
  void auctionOfOneTenantIsInvisibleToAnother() throws SQLException {
    AuctionSummaryRows.insert(dataSource, "tech", "Samo tech", "ACTIVE", Instant.now().plus(1, ChronoUnit.DAYS));

    given()
        .header(TenantRequestFilter.TENANT_HEADER, "tech")
        .when()
        .get("/api/v1/auctions")
        .then()
        .statusCode(200)
        .body("items.title", contains("Samo tech"));

    given()
        .header(TenantRequestFilter.TENANT_HEADER, "avto")
        .when()
        .get("/api/v1/auctions")
        .then()
        .statusCode(200)
        .body("items", hasSize(0)).body("totalCount", is(0));
  }
}
