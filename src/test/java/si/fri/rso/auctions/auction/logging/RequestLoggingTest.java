package si.fri.rso.auctions.auction.logging;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.matchesPattern;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import jakarta.inject.Inject;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.LogRecord;
import org.jboss.logmanager.ExtHandler;
import org.jboss.logmanager.ExtLogRecord;
import org.jboss.logmanager.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import si.fri.rso.auctions.auction.clients.catalog.FakeCatalog;
import si.fri.rso.auctions.auction.security.Roles;
import si.fri.rso.auctions.auction.service.impl.AuctionCommandServiceImpl;
import si.fri.rso.auctions.auction.support.AuctionSummaryRows;
import si.fri.rso.auctions.auction.support.TestTokens;
import si.fri.rso.auctions.auction.tenancy.TenantRequestFilter;

/** The request's id and tenant reach the answer and the log lines written on the way. */
@QuarkusTest
class RequestLoggingTest {

  @Inject FakeCatalog catalog;
  @Inject AgroalDataSource dataSource;

  private final List<Map<String, String>> contexts = new CopyOnWriteArrayList<>();
  private final ExtHandler handler =
      new ExtHandler() {
        @Override
        public void publish(LogRecord record) {
          contexts.add(ExtLogRecord.wrap(record).getMdcCopy());
        }
      };
  private final Logger logger = Logger.getLogger(AuctionCommandServiceImpl.class.getName());

  @BeforeEach
  void listen() {
    catalog.reset();
    logger.addHandler(handler);
  }

  @AfterEach
  void reset() throws SQLException {
    logger.removeHandler(handler);
    AuctionSummaryRows.deleteAll(dataSource, "avto");
  }

  @Test
  void logLinesCarryTheRequestIdAndTheTenant() {
    String requestId = UUID.randomUUID().toString();
    given()
        .header(RequestIdFilter.HEADER, requestId)
        .header(TenantRequestFilter.TENANT_HEADER, "avto")
        .auth()
        .oauth2(TestTokens.user().subject("seller-1").roles(Roles.SELLER).sign())
        .contentType(ContentType.JSON)
        .body(
            Map.of(
                "itemId", UUID.randomUUID(),
                "startingPrice", 100,
                "endsAt", Instant.now().plus(Duration.ofDays(3)).toString()))
        .post("/api/v1/auctions")
        .then()
        .statusCode(201)
        .header(RequestIdFilter.HEADER, is(requestId));

    assertEquals(1, contexts.size());
    assertEquals(requestId, contexts.getFirst().get(LogContext.REQUEST_ID));
    assertEquals("avto", contexts.getFirst().get(LogContext.TENANT));
  }

  @Test
  void anIdThatCouldForgeLogLinesIsReplaced() {
    given()
        .header(RequestIdFilter.HEADER, "x\" ERROR forged")
        .get("/q/health/live")
        .then()
        .header(RequestIdFilter.HEADER, matchesPattern("[0-9a-f-]{36}"));
  }
}
