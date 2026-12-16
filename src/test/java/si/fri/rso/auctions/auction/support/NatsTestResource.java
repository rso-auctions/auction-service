package si.fri.rso.auctions.auction.support;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.util.Map;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/**
 * A NATS server with JetStream for every {@code @QuarkusTest}, the version the cluster runs. Without it the tests
 * would connect to whatever listens on localhost:4222 (the Docker Compose NATS) and consume its events.
 */
@QuarkusTestResource(value = NatsTestResource.class, restrictToAnnotatedClass = false)
public class NatsTestResource implements QuarkusTestResourceLifecycleManager {

  private GenericContainer<?> nats;

  @Override
  public Map<String, String> start() {
    nats =
        new GenericContainer<>("docker.io/library/nats:2.15.3-alpine")
            .withCommand("-js")
            .withExposedPorts(4222)
            .waitingFor(Wait.forLogMessage(".*Server is ready.*", 1));
    nats.start();
    return Map.of("rso.nats.url", "nats://" + nats.getHost() + ":" + nats.getMappedPort(4222));
  }

  @Override
  public void stop() {
    if (nats != null) {
      nats.stop();
    }
  }
}
