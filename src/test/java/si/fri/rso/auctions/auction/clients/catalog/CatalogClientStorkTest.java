package si.fri.rso.auctions.auction.clients.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import si.fri.rso.auctions.auction.tenancy.TenantScope;

/**
 * The client as configured for the cluster, through Stork, except that the instances come from a fixed list instead
 * of DNS (the headless Service exists only in Kubernetes). Checks the Stork wiring the other tests bypass.
 */
@QuarkusTest
@TestProfile(CatalogClientStorkTest.StorkProfile.class)
class CatalogClientStorkTest {

  /** A free port, fixed before the application starts, because the Stork address list must name it. */
  static final int PORT = freePort();

  @Inject CatalogClient client;
  @Inject FakeCatalog fake;
  @Inject TenantScope tenantScope;

  @Test
  void callsGoThroughStork() {
    fake.reset();
    UUID id = UUID.randomUUID();

    CatalogItem item = tenantScope.call("avto", () -> client.getItemForAuction(id));

    assertEquals(id, item.id());
    assertEquals(1, fake.calls());
  }

  private static int freePort() {
    try (ServerSocket socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  public static class StorkProfile implements QuarkusTestProfile {
    @Override
    public Map<String, String> getConfigOverrides() {
      return Map.of(
          "quarkus.grpc.server.test-port", String.valueOf(PORT),
          "quarkus.grpc.clients.catalog.host", "catalog-service",
          "quarkus.grpc.clients.catalog.name-resolver", "stork",
          "quarkus.stork.catalog-service.service-discovery.type", "static",
          "quarkus.stork.catalog-service.service-discovery.address-list", "localhost:" + PORT);
    }
  }
}
