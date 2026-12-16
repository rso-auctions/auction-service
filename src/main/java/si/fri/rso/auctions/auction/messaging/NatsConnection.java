package si.fri.rso.auctions.auction.messaging;

import io.nats.client.Connection;
import io.nats.client.ConnectionListener;
import io.nats.client.Consumer;
import io.nats.client.ErrorListener;
import io.nats.client.JetStreamSubscription;
import io.nats.client.Nats;
import io.nats.client.Options;
import io.quarkus.runtime.ShutdownEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.event.Reception;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/**
 * The service's one connection to NATS, opened in the background: the service starts and serves its API whether NATS
 * is there or not, and the client keeps reconnecting on its own. Until the first connection, {@link #get()} fails,
 * and its callers try again later. State changes are logged once each, not every reconnect attempt.
 */
@ApplicationScoped
public class NatsConnection {

  private static final Logger LOG = Logger.getLogger(NatsConnection.class);

  private final String url;
  // Daemon threads of our own: a connect attempt that never succeeds cannot keep the JVM from exiting.
  private final ExecutorService executor =
      Executors.newCachedThreadPool(Thread.ofPlatform().daemon().name("nats-", 0).factory());
  private volatile Connection connection;
  private volatile boolean connected;

  public NatsConnection(@ConfigProperty(name = "rso.nats.url") String url) throws InterruptedException {
    this.url = url;
    Options options =
        Options.builder()
            .server(url)
            .connectionName("auction-service")
            .maxReconnects(-1)
            .reconnectWait(Duration.ofSeconds(2))
            .connectionTimeout(Duration.ofSeconds(2))
            .executor(executor)
            .connectionListener(this::onEvent)
            .errorListener(new QuietErrors())
            .build();
    Nats.connectAsynchronously(options, true);
  }

  /** The connection; fails while NATS has never been reached. */
  public Connection get() {
    Connection current = connection;
    if (current == null) {
      throw new IllegalStateException("NATS " + url + " not reached yet");
    }
    return current;
  }

  private void onEvent(Connection conn, ConnectionListener.Events event) {
    switch (event) {
      case CONNECTED, RECONNECTED -> {
        connection = conn;
        connected = true;
        LOG.infof("NATS %s: %s", url, event);
      }
      case DISCONNECTED -> {
        if (connected) {
          connected = false;
          LOG.warnf("NATS %s: disconnected; reconnecting", url);
        }
      }
      default -> LOG.debugf("NATS %s: %s", url, event);
    }
  }

  // Only if the bean was ever created.
  void onStop(@Observes(notifyObserver = Reception.IF_EXISTS) ShutdownEvent event) throws InterruptedException {
    Connection current = connection;
    if (current != null) {
      current.close();
    }
    executor.shutdownNow();
  }

  /** The client's errors at a level that does not flood the log during an outage (default: SEVERE every 2 s). */
  private static final class QuietErrors implements ErrorListener {
    @Override
    public void errorOccurred(Connection conn, String error) {
      LOG.warnf("NATS error: %s", error);
    }

    @Override
    public void exceptionOccurred(Connection conn, Exception exp) {
      LOG.debugf("NATS client: %s", exp.toString());
    }

    @Override
    public void heartbeatAlarm(
        Connection conn, JetStreamSubscription sub, long lastStreamSequence, long lastConsumerSequence) {
      LOG.infof("NATS: missed heartbeats on a consumer; it pulls again");
    }

    @Override
    public void slowConsumerDetected(Connection conn, Consumer consumer) {
      LOG.warn("NATS: slow consumer");
    }
  }
}
