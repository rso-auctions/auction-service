package si.fri.rso.auctions.auction.tenancy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.agroal.api.AgroalDataSource;
import io.quarkus.arc.Arc;
import io.quarkus.arc.ManagedContext;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.jboss.logging.MDC;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import si.fri.rso.auctions.auction.lib.dto.AuctionPage;
import si.fri.rso.auctions.auction.lib.dto.AuctionQuery;
import si.fri.rso.auctions.auction.logging.LogContext;
import si.fri.rso.auctions.auction.service.AuctionQueryService;
import si.fri.rso.auctions.auction.support.AuctionSummaryRows;

/** The path NATS consumers and gRPC handlers will take: no HTTP request, tenant set by {@link TenantScope}. */
@QuarkusTest
class TenantScopeTest {

  private static final AuctionQuery ALL = new AuctionQuery(null, null, 0, 20);

  @Inject TenantScope tenantScope;
  @Inject AuctionQueryService auctionQueryService;

  @Inject AgroalDataSource dataSource;

  @AfterEach
  void cleanUp() throws SQLException {
    AuctionSummaryRows.deleteAll(dataSource, "avto", "tech");
  }

  @Test
  void runsServiceAsTenantWithoutHttpRequest() throws SQLException {
    AuctionSummaryRows.insert(dataSource, "tech", "Samo tech", "ACTIVE", Instant.now().plus(1, ChronoUnit.DAYS));

    AuctionPage tech = tenantScope.call("tech", () -> auctionQueryService.find(ALL));
    assertEquals(1, tech.totalCount());
    assertEquals("Samo tech", tech.items().getFirst().title());
    assertEquals(0, tenantScope.call("avto", () -> auctionQueryService.find(ALL)).totalCount());
  }

  @Test
  void logLinesHaveTheTenantOnlyInside() {
    try (var _ = LogContext.withTenant("avto")) {
      assertEquals("tech", tenantScope.call("tech", () -> MDC.get(LogContext.TENANT)));
      assertEquals("avto", MDC.get(LogContext.TENANT));
    }
    assertNull(MDC.get(LogContext.TENANT));
  }

  @Test
  void rejectsUnknownTenant() {
    assertThrows(UnknownTenantException.class, () -> tenantScope.call("unknown", () -> auctionQueryService.find(ALL)));
  }

  @Test
  void queryWithoutTenantFailsInsteadOfFallingBack() {
    ManagedContext requestContext = Arc.container().requestContext();
    requestContext.activate();
    try {
      assertThrows(RuntimeException.class, () -> auctionQueryService.find(ALL));
    } finally {
      requestContext.terminate();
    }
  }
}
