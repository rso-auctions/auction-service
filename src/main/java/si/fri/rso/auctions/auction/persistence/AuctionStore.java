package si.fri.rso.auctions.auction.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;
import si.fri.rso.auctions.auction.domain.Auction;
import si.fri.rso.auctions.auction.domain.AuctionSnapshot;
import si.fri.rso.auctions.auction.events.AuctionEvent;

/**
 * Reads and extends auctions on the write side. An auction is its events; so that a popular one with thousands of
 * bids does not read them all before each bid, its state is saved after every {@code rso.events.snapshot-interval}
 * events, and reading starts there.
 *
 * <p>A snapshot is written in the transaction that appends the event it includes, so it never contains an event that
 * lost the race for its version. All methods need the caller's transaction.
 */
@ApplicationScoped
public class AuctionStore {

  private static final Logger LOG = Logger.getLogger(AuctionStore.class);

  /** Events read at once, so that a long stream without a usable snapshot does not fill the memory. */
  private static final int BATCH = 500;

  /**
   * An auction as read from the database.
   *
   * @param snapshotVersion version of the snapshot it was built on, 0 without one
   * @param eventsRead events read and applied after that
   */
  public record StoredAuction(Auction auction, int snapshotVersion, int eventsRead) {}

  private final EntityManager entityManager;
  private final AuctionEventRepository events;
  private final ObjectMapper json;
  private final ObjectReader snapshotReader;
  private final int snapshotInterval;

  public AuctionStore(
      EntityManager entityManager,
      AuctionEventRepository events,
      ObjectMapper json,
      @ConfigProperty(name = "rso.events.snapshot-interval") int snapshotInterval) {
    if (snapshotInterval < 1) {
      throw new IllegalArgumentException("rso.events.snapshot-interval must be at least 1");
    }
    this.entityManager = entityManager;
    this.events = events;
    this.json = json;
    // Strict: a field that was added or renamed without a new SCHEMA_VERSION must not silently be null.
    this.snapshotReader =
        json.readerFor(AuctionSnapshot.class)
            .with(
                DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES);
    this.snapshotInterval = snapshotInterval;
  }

  /** The auction in its current state; empty if there is no such auction. */
  public Optional<StoredAuction> find(UUID auctionId) {
    Auction auction = snapshot(auctionId).map(Auction::from).orElse(null);
    int snapshotVersion = auction == null ? 0 : auction.version();

    int read = 0;
    List<AuctionEvent> batch;
    do {
      batch = events.load(auctionId, snapshotVersion + read, BATCH);
      if (auction == null) {
        if (batch.isEmpty()) {
          return Optional.empty();
        }
        auction = Auction.from(batch);
      } else {
        batch.forEach(auction::apply);
      }
      read += batch.size();
    } while (batch.size() == BATCH);
    return Optional.of(new StoredAuction(auction, snapshotVersion, read));
  }

  /**
   * Applies the event to the auction and appends it as the next version. If another writer took that version, this
   * fails on the unique {@link Constraints#EVENT_VERSION}.
   */
  public void append(StoredAuction stored, AuctionEvent event, Instant occurredAt) {
    Auction auction = stored.auction();
    auction.apply(event);
    events.append(auction.id(), auction.version(), event, occurredAt);
    if (auction.version() - stored.snapshotVersion() >= snapshotInterval) {
      save(auction.snapshot(), occurredAt);
    }
  }

  private Optional<AuctionSnapshot> snapshot(UUID auctionId) {
    List<?> rows =
        entityManager
            .createNativeQuery(
                "select cast(state as text) from auction_snapshots where stream_id = :id and schema_version = :schema",
                String.class)
            .setParameter("id", auctionId)
            .setParameter("schema", AuctionSnapshot.SCHEMA_VERSION)
            .getResultList();
    if (rows.isEmpty()) {
      return Optional.empty();
    }
    try {
      return Optional.of(snapshotReader.readValue((String) rows.getFirst()));
    } catch (JsonProcessingException e) {
      // Only a shortcut: the events have everything, so nobody has to wait until this is repaired.
      LOG.warnf("Snapshot of auction %s cannot be read, using its events: %s", auctionId, e.getMessage());
      return Optional.empty();
    }
  }

  private void save(AuctionSnapshot snapshot, Instant now) {
    String state;
    try {
      state = json.writeValueAsString(snapshot);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Cannot serialise the snapshot of auction " + snapshot.id(), e);
    }
    entityManager
        .createNativeQuery(
            """
            insert into auction_snapshots (stream_id, version, schema_version, state, created_at)
            values (:id, :version, :schema, cast(:state as jsonb), :now)
            on conflict (stream_id) do update
            set version = excluded.version, schema_version = excluded.schema_version, state = excluded.state,
                created_at = excluded.created_at
            """)
        .setParameter("id", snapshot.id())
        .setParameter("version", snapshot.version())
        .setParameter("schema", AuctionSnapshot.SCHEMA_VERSION)
        .setParameter("state", state)
        .setParameter("now", now)
        .executeUpdate();
  }
}
