package si.fri.rso.auctions.auction.messaging;

import io.nats.client.JetStream;
import io.nats.client.JetStreamApiException;
import io.nats.client.PublishOptions;
import io.nats.client.impl.Headers;
import io.nats.client.impl.NatsMessage;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;
import si.fri.rso.auctions.auction.logging.LogContext;
import si.fri.rso.auctions.auction.tenancy.TenantRegistry;
import si.fri.rso.auctions.auction.tenancy.TenantScope;

/**
 * Publishes the stored auction events to NATS (transactional outbox: the event log is the outbox). An event is
 * written in the same transaction as the change it describes, so it can never be lost or published for a change
 * that was rolled back; the relay then publishes it at least once:
 *
 * <ol>
 *   <li>per tenant, it takes the tenant's relay lock (a PostgreSQL advisory lock held until the transaction ends):
 *       one replica at a time publishes a tenant's events, in order, so the events of one auction never overtake
 *       each other; another replica skips the tenant until the next tick;
 *   <li>reads the oldest events without published_at;
 *   <li>publishes each one, without its secret fields, and waits for JetStream's acknowledgement, with the event
 *       id as Nats-Msg-Id;
 *   <li>sets published_at for those that were acknowledged, in the same transaction.
 * </ol>
 *
 * A crash between 2 and 3 publishes the events again: JetStream drops a repeat within its duplicate window, and the
 * consumers are idempotent for a later one. While NATS is unreachable, nothing is marked and the events wait. A
 * failure of one tenant does not hold up the others.
 */
@ApplicationScoped
public class EventRelay {

  private static final Logger LOG = Logger.getLogger(EventRelay.class);

  /** Message header with the auction's id. */
  public static final String AUCTION_ID_HEADER = "Rso-Auction-Id";

  private static final Duration PUBLISH_TIMEOUT = Duration.ofSeconds(2);

  /**
   * Fields of the stored events that never leave this service: no consumer needs a bidder's maximum or the reserve
   * price, and every pod that can reach NATS could read them there.
   */
  private static final String SECRET_FIELDS = "array['maxAmount', 'reservePrice']";

  private final NatsConnection nats;
  private final TenantRegistry tenants;
  private final TenantScope tenantScope;
  private final EntityManager entityManager;
  private final int batchSize;

  private volatile boolean streamReady;
  /** Tenants whose last batch failed, and "stream" for the stream itself. */
  private final Outages outages = new Outages();

  public EventRelay(
      NatsConnection nats,
      TenantRegistry tenants,
      TenantScope tenantScope,
      EntityManager entityManager,
      @ConfigProperty(name = "rso.events.batch-size") int batchSize) {
    this.nats = nats;
    this.tenants = tenants;
    this.tenantScope = tenantScope;
    this.entityManager = entityManager;
    this.batchSize = batchSize;
  }

  @Scheduled(
      every = "${rso.events.relay-interval}",
      delayed = "${rso.events.relay-interval}",
      concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
  void tick() {
    publishPending();
  }

  /** Publishes what is waiting, for every tenant; returns how many events were published. */
  public int publishPending() {
    if (!streamReady) {
      try {
        AuctionStream.ensure(nats.get().jetStreamManagement());
        streamReady = true;
        recovered("stream");
        LOG.infof("Stream %s is ready", AuctionStream.NAME);
      } catch (IOException | JetStreamApiException | RuntimeException e) {
        failed("stream", e);
        return 0;
      }
    }
    int published = 0;
    for (String tenant : tenants.ids()) {
      try (var _ = LogContext.withTenant(tenant)) {
        published += publishPending(tenant);
      }
    }
    return published;
  }

  private int publishPending(String tenant) {
    int published = 0;
    try {
      Batch batch;
      do {
        batch = tenantScope.call(tenant, () -> QuarkusTransaction.requiringNew().call(() -> publishBatch(tenant)));
        published += batch.published();
        // Thrown only now, after the transaction committed the events that were acknowledged before it.
        if (batch.failure() != null) {
          throw batch.failure();
        }
      } while (batch.published() == batchSize);
      recovered(tenant);
    } catch (Exception e) {
      failed(tenant, e);
      // The stream may have been deleted or changed: check it again before the next tick publishes.
      streamReady = false;
    }
    return published;
  }

  private void failed(String key, Exception e) {
    outages
        .failed(key, Instant.now())
        .ifPresent(
            lasting -> {
              if (lasting.isZero()) {
                LOG.warnf("Events (%s) cannot be published now (%s); they wait in the event log", key, e);
              } else {
                // An alert looks for "have waited for NATS" (platform repository, monitoring/alerting).
                LOG.warnf("Events (%s) have waited for NATS for %d minutes (%s)", key, lasting.toMinutes(), e);
              }
            });
  }

  private void recovered(String key) {
    if (outages.recovered(key)) {
      LOG.infof("Publishing events (%s) works again", key);
    }
  }

  /** What one batch published, and why it stopped early (or null). */
  private record Batch(int published, Exception failure) {}

  /**
   * One batch of one tenant, inside its transaction. Stops at the first event NATS does not accept; what was
   * acknowledged before it is marked, the rest waits for the next tick.
   */
  private Batch publishBatch(String tenant) {
    Boolean locked =
        (Boolean)
            entityManager
                .createNativeQuery("select pg_try_advisory_xact_lock(hashtext(:key))")
                .setParameter("key", "auction-events-relay:" + tenant)
                .getSingleResult();
    if (!Boolean.TRUE.equals(locked)) {
      return new Batch(0, null); // another replica is publishing this tenant's events
    }
    @SuppressWarnings("unchecked")
    List<Object[]> rows =
        entityManager
            .createNativeQuery(
                "select position, event_id, type, schema_version, stream_id, cast(payload - "
                    + SECRET_FIELDS
                    + " as text) from auction_events"
                    + " where published_at is null order by position limit :limit")
            .setParameter("limit", batchSize)
            .getResultList();
    if (rows.isEmpty()) {
      return new Batch(0, null);
    }
    List<Long> done = new ArrayList<>();
    Exception failure = null;
    try {
      JetStream js = nats.get().jetStream();
      for (Object[] row : rows) {
        String type = (String) row[2];
        Headers headers =
            new Headers()
                .add("Rso-Tenant", tenant)
                .add("Rso-Event-Type", type)
                .add("Rso-Schema-Version", String.valueOf(row[3]))
                .add(AUCTION_ID_HEADER, row[4].toString());
        NatsMessage message =
            NatsMessage.builder()
                .subject(AuctionStream.subject(tenant, type))
                .headers(headers)
                .data(((String) row[5]).getBytes(StandardCharsets.UTF_8))
                .build();
        js.publish(
            message,
            PublishOptions.builder()
                .messageId(((UUID) row[1]).toString())
                .expectedStream(AuctionStream.NAME)
                .streamTimeout(PUBLISH_TIMEOUT)
                .build());
        done.add(((Number) row[0]).longValue());
      }
    } catch (IOException | JetStreamApiException | RuntimeException e) {
      failure = e;
    }
    if (!done.isEmpty()) {
      entityManager
          .createNativeQuery("update auction_events set published_at = now() where position in (:positions)")
          .setParameter("positions", done)
          .executeUpdate();
    }
    return new Batch(done.size(), failure);
  }
}
