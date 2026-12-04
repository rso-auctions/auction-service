package si.fri.rso.auctions.auction.clients.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.grpc.Status;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;
import io.smallrye.faulttolerance.api.CircuitBreakerState;
import jakarta.inject.Inject;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import si.fri.rso.auctions.auction.tenancy.TenantScope;
import si.fri.rso.auctions.contracts.catalog.v1.GetItemForAuctionResponse;
import si.fri.rso.auctions.contracts.catalog.v1.ItemForAuction;
import si.fri.rso.auctions.contracts.catalog.v1.ItemStatus;

@QuarkusTest
class CatalogClientTest {

  @Inject CatalogClient client;
  @Inject FakeCatalog fake;
  @Inject TenantScope tenantScope;
  @Inject CircuitBreakerMaintenance circuitBreakers;

  @BeforeEach
  void reset() {
    fake.reset();
    circuitBreakers.resetAll();
  }

  @Test
  void returnsItemAndSendsTenant() {
    UUID id = UUID.randomUUID();

    CatalogItem item = get("avto", id);

    assertEquals(id, item.id());
    assertEquals("seller-1", item.sellerId());
    assertEquals("Golf", item.title());
    assertEquals("VEHICLES", item.categoryCode());
    assertEquals(CatalogItemStatus.APPROVED, item.status());
    assertEquals("https://img.example/golf.jpg", item.thumbnailUrl());
    assertEquals("avto", fake.lastTenant());
  }

  @Test
  void emptyThumbnailAndUnknownStatus() {
    fake.thenAnswer(
        request ->
            io.smallrye.mutiny.Uni.createFrom()
                .item(
                    GetItemForAuctionResponse.newBuilder()
                        .setItem(
                            ItemForAuction.newBuilder()
                                .setItemId(request.getItemId())
                                .setStatusValue(99)) // a status from a newer contract
                        .build()));

    CatalogItem item = get("tech", UUID.randomUUID());

    assertNull(item.thumbnailUrl());
    assertEquals(CatalogItemStatus.UNKNOWN, item.status());
  }

  @Test
  void missingItemIsNotRetried() {
    fake.alwaysAnswer(FakeCatalog.fail(Status.NOT_FOUND));

    assertThrows(CatalogItemNotFoundException.class, () -> get("avto", UUID.randomUUID()));
    assertEquals(1, fake.calls());
  }

  @Test
  void transientFailureIsRetried() {
    fake.thenAnswer(FakeCatalog.fail(Status.UNAVAILABLE));
    fake.thenAnswer(FakeCatalog.fail(Status.UNAVAILABLE));

    CatalogItem item = get("avto", UUID.randomUUID());

    assertEquals(CatalogItemStatus.APPROVED, item.status());
    assertEquals(3, fake.calls());
  }

  @Test
  void persistentFailureFallsBackToUnavailable() {
    fake.alwaysAnswer(FakeCatalog.fail(Status.UNAVAILABLE));

    assertThrows(CatalogUnavailableException.class, () -> get("avto", UUID.randomUUID()));
    assertEquals(3, fake.calls()); // first attempt and two retries
  }

  @Test
  void slowAnswerHitsTheDeadline() {
    fake.alwaysAnswer(FakeCatalog.slow(Duration.ofSeconds(2))); // deadline in tests: 300 ms

    long start = System.nanoTime();
    assertThrows(CatalogUnavailableException.class, () -> get("avto", UUID.randomUUID()));

    assertEquals(3, fake.calls());
    assertTrue(Duration.ofNanos(System.nanoTime() - start).compareTo(Duration.ofSeconds(2)) < 0);
  }

  @Test
  void wrongCallIsNotRetried() {
    fake.alwaysAnswer(FakeCatalog.fail(Status.INVALID_ARGUMENT));

    assertThrows(IllegalStateException.class, () -> get("avto", UUID.randomUUID()));
    assertEquals(1, fake.calls());
  }

  @Test
  void openCircuitFailsFastWithoutCalling() {
    fake.alwaysAnswer(FakeCatalog.fail(Status.UNAVAILABLE));
    // 4 calls x 3 attempts: more than the 10 attempts the breaker looks at, all failed.
    for (int i = 0; i < 4; i++) {
      assertThrows(CatalogUnavailableException.class, () -> get("avto", UUID.randomUUID()));
    }
    assertEquals(CircuitBreakerState.OPEN, circuitBreakers.currentState(CatalogClient.CIRCUIT_BREAKER));
    int callsWhenOpened = fake.calls();
    fake.alwaysAnswer(FakeCatalog::approvedItem); // catalog is healthy again, but the breaker is still open

    assertThrows(CatalogUnavailableException.class, () -> get("avto", UUID.randomUUID()));
    assertEquals(callsWhenOpened, fake.calls());
  }

  private CatalogItem get(String tenant, UUID itemId) {
    return tenantScope.call(tenant, () -> client.getItemForAuction(itemId));
  }
}
