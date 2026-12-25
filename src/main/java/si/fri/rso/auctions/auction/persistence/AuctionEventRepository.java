package si.fri.rso.auctions.auction.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import si.fri.rso.auctions.auction.events.AuctionEnded;
import si.fri.rso.auctions.auction.events.AuctionEvent;
import si.fri.rso.auctions.auction.events.AuctionScheduled;
import si.fri.rso.auctions.auction.events.AuctionStarted;
import si.fri.rso.auctions.auction.events.BidPlaced;
import si.fri.rso.auctions.auction.persistence.models.AuctionEventEntity;

/** The event log of auctions: appends events, reads streams. */
@ApplicationScoped
public class AuctionEventRepository implements PanacheRepositoryBase<AuctionEventEntity, Long> {

  private final ObjectMapper objectMapper;

  public AuctionEventRepository(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  /**
   * Appends an event to the stream at the given version. A version that is already taken (another writer appended
   * first) fails here on the unique {@link Constraints#EVENT_VERSION}.
   */
  public AuctionEventEntity append(UUID streamId, int version, AuctionEvent event, Instant occurredAt) {
    String payload;
    try {
      payload = objectMapper.writeValueAsString(event);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Cannot serialise " + event.type(), e);
    }
    AuctionEventEntity entity =
        new AuctionEventEntity(
            UUID.randomUUID(), streamId, version, event.type(), event.schemaVersion(), payload, occurredAt);
    persistAndFlush(entity);
    return entity;
  }

  /** All events of one auction, oldest first; empty if there is no such auction. */
  public List<AuctionEvent> load(UUID streamId) {
    return list("streamId = ?1 order by version", streamId).stream().map(this::read).toList();
  }

  /** The tenant's events of all auctions after a position, in the order they were appended. */
  public List<AuctionEventEntity> after(long position, int limit) {
    return find("position > ?1 order by position", position).page(0, limit).list();
  }

  /** The event a stored row holds. A type or schema version this code does not know is an error, never skipped. */
  public AuctionEvent read(AuctionEventEntity stored) {
    Class<? extends AuctionEvent> type =
        switch (stored.getType() + " " + stored.getSchemaVersion()) {
          case AuctionScheduled.TYPE + " 1" -> AuctionScheduled.class;
          case AuctionStarted.TYPE + " 1" -> AuctionStarted.class;
          case BidPlaced.TYPE + " 1" -> BidPlaced.class;
          case AuctionEnded.TYPE + " 1" -> AuctionEnded.class;
          default ->
              throw new IllegalStateException(
                  "Event %s has unknown type %s, schema version %d"
                      .formatted(stored.getEventId(), stored.getType(), stored.getSchemaVersion()));
        };
    try {
      return objectMapper.readValue(stored.getPayload(), type);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Cannot read event " + stored.getEventId(), e);
    }
  }
}
