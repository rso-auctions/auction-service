package si.fri.rso.auctions.auction.live;

import io.nats.client.Dispatcher;
import io.nats.client.Message;
import io.quarkus.scheduler.Scheduled;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import io.smallrye.mutiny.subscription.BackPressureStrategy;
import io.smallrye.mutiny.subscription.MultiEmitter;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jboss.logging.Logger;
import si.fri.rso.auctions.auction.exceptions.AuctionNotFoundException;
import si.fri.rso.auctions.auction.lib.dto.AuctionSummary;
import si.fri.rso.auctions.auction.messaging.EventRelay;
import si.fri.rso.auctions.auction.messaging.NatsConnection;
import si.fri.rso.auctions.auction.service.AuctionQueryService;
import si.fri.rso.auctions.auction.tenancy.TenantScope;

/**
 * Pushes changes of an auction to everyone who watches it on this replica.
 *
 * <p>A bid may be accepted by any replica, so each one listens to the events of all of them on NATS: with a plain
 * subscription of its own, not a shared durable consumer, because every replica needs every event and only while it
 * runs. An event says only <em>which</em> auction changed. What the watchers get is read from the read model, once per
 * event however many they are, in the same public form as GET /auctions/{id}.
 *
 * <p>Such a subscription may miss an event (NATS or the connection down). So the watched auctions are also read every
 * few seconds: without NATS the price comes later, but it comes.
 */
@ApplicationScoped
public class LiveAuctions {

  private static final Logger LOG = Logger.getLogger(LiveAuctions.class);

  private record Key(String tenantId, UUID auctionId) {}

  private final NatsConnection nats;
  private final TenantScope tenantScope;
  private final AuctionQueryService auctions;
  private final Map<Key, Set<Watcher>> watchers = new ConcurrentHashMap<>();
  /** Whether the last read failed: an outage is logged once, not once per auction and refresh. */
  private final AtomicBoolean failing = new AtomicBoolean();
  private Dispatcher subscription;

  public LiveAuctions(NatsConnection nats, TenantScope tenantScope, AuctionQueryService auctions) {
    this.nats = nats;
    this.tenantScope = tenantScope;
    this.auctions = auctions;
  }

  /** The auction as it is now, then again after every visible change, until the watcher goes away. */
  public Multi<AuctionSummary> watch(String tenantId, UUID auctionId) {
    Key key = new Key(tenantId, auctionId);
    return Multi.createFrom()
        .<AuctionSummary>emitter(
            emitter -> {
              Watcher watcher = new Watcher(emitter);
              // First listed, then read: a change in between reaches the watcher one way or the other.
              watchers.compute(
                  key,
                  (k, all) -> {
                    Set<Watcher> set = all == null ? ConcurrentHashMap.newKeySet() : all;
                    set.add(watcher);
                    return set;
                  });
              emitter.onTermination(
                  () ->
                      watchers.computeIfPresent(
                          key,
                          (k, all) -> {
                            all.remove(watcher);
                            return all.isEmpty() ? null : all;
                          }));
              Infrastructure.getDefaultWorkerPool().execute(() -> refresh(key));
            },
            // A slow client gets the latest state, not every state in between.
            BackPressureStrategy.LATEST);
  }

  /** Number of open streams on this replica. */
  public int watcherCount() {
    return watchers.values().stream().mapToInt(Set::size).sum();
  }

  @Scheduled(every = "${rso.live.refresh-interval}", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
  public void refreshAll() {
    watchers.keySet().forEach(this::refresh);
  }

  /**
   * Once, as soon as NATS is first reached (it connects in the background); the client renews the subscription itself
   * after each reconnect.
   */
  @Scheduled(every = "1s", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
  public synchronized void subscribe() {
    if (subscription != null) {
      return;
    }
    try {
      subscription = nats.get().createDispatcher(this::onEvent).subscribe("auction.*.*");
    } catch (IllegalStateException e) {
      LOG.debugf("Live prices without NATS for now: %s", e.getMessage());
    }
  }

  /** Subject auction.&lt;tenant&gt;.&lt;type&gt;; the relay publishes after the commit, so the read model is up to date. */
  private void onEvent(Message message) {
    try {
      String auctionId = message.hasHeaders() ? message.getHeaders().getFirst(EventRelay.AUCTION_ID_HEADER) : null;
      if (auctionId == null) {
        return; // published by a version before live prices; the next refresh has the change
      }
      Key key = new Key(message.getSubject().split("\\.")[1], UUID.fromString(auctionId));
      if (watchers.containsKey(key)) {
        refresh(key);
      }
    } catch (RuntimeException e) {
      LOG.warnf("Event %s cannot be used for live prices: %s", message.getSubject(), e);
    }
  }

  private void refresh(Key key) {
    try {
      AuctionQueryService.Versioned current =
          tenantScope.call(key.tenantId(), () -> auctions.getVersioned(key.auctionId()));
      watchers.getOrDefault(key, Set.of()).forEach(watcher -> watcher.offer(current));
      if (failing.compareAndSet(true, false)) {
        LOG.info("Watched auctions can be read again");
      }
    } catch (AuctionNotFoundException e) {
      LOG.debugf("Watched auction %s is not in the read model", key.auctionId());
    } catch (RuntimeException e) {
      if (failing.compareAndSet(false, true)) {
        LOG.warnf("Watched auctions cannot be read now (%s); trying again every refresh", e);
      }
    }
  }

  /** One client. Reads run on several threads, so an older state may arrive after a newer one; it is dropped. */
  private static final class Watcher {

    private final MultiEmitter<? super AuctionSummary> emitter;
    private long version;
    private AuctionSummary shown;

    Watcher(MultiEmitter<? super AuctionSummary> emitter) {
      this.emitter = emitter;
    }

    synchronized void offer(AuctionQueryService.Versioned current) {
      // Unchanged: a repeated read, or the leader raised their own maximum, which nobody may learn from the stream.
      if (current.version() < version || current.auction().equals(shown)) {
        return;
      }
      version = current.version();
      shown = current.auction();
      emitter.emit(shown);
    }
  }
}
