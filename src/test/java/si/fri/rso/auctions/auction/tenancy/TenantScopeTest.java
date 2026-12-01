package si.fri.rso.auctions.auction.tenancy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.agroal.api.AgroalDataSource;
import io.quarkus.arc.Arc;
import io.quarkus.arc.ManagedContext;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import si.fri.rso.auctions.auction.lib.dto.AuctionSummary;
import si.fri.rso.auctions.auction.service.AuctionQueryService;
import si.fri.rso.auctions.auction.support.AuctionSummaryRows;

/** The path NATS consumers and gRPC handlers will take: no HTTP request, tenant set by {@link TenantScope}. */
@QuarkusTest
class TenantScopeTest {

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

    List<AuctionSummary> tech = tenantScope.call("tech", () -> auctionQueryService.getAll());
    assertEquals(1, tech.size());
    assertEquals("Samo tech", tech.getFirst().title());
    assertEquals(0, tenantScope.call("avto", () -> auctionQueryService.getAll()).size());
  }

  @Test
  void rejectsUnknownTenant() {
    assertThrows(UnknownTenantException.class, () -> tenantScope.call("unknown", auctionQueryService::getAll));
  }

  @Test
  void queryWithoutTenantFailsInsteadOfFallingBack() {
    ManagedContext requestContext = Arc.container().requestContext();
    requestContext.activate();
    try {
      assertThrows(RuntimeException.class, () -> auctionQueryService.getAll());
    } finally {
      requestContext.terminate();
    }
  }
}
