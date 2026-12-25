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

  /**
   * Events of one auction after a version, oldest first. Only the columns needed, not entities: Hibernate would keep
   * those, with a copy of each, until the end of the transaction.
   */
  public List<AuctionEvent> load(UUID streamId, int afterVersion, int limit) {
    return getEntityManager()
        .createQuery(
            """
            select e.eventId, e.type, e.schemaVersion, e.payload from AuctionEventEntity e
            where e.streamId = :stream and e.version > :version order by e.version
            """,
            Object[].class)
        .setParameter("stream", streamId)
        .setParameter("version", afterVersion)
        .setMaxResults(limit)
        .getResultList()
        .stream()
        .map(row -> read((UUID) row[0], (String) row[1], (int) row[2], (String) row[3]))
        .toList();
  }

  /** The tenant's events of all auctions after a position, in the order they were appended. */
  public List<AuctionEventEntity> after(long position, int limit) {
    return find("position > ?1 order by position", position).page(0, limit).list();
  }

  /** The event a stored row holds. A type or schema version this code does not know is an error, never skipped. */
  public AuctionEvent read(AuctionEventEntity stored) {
    return read(stored.getEventId(), stored.getType(), stored.getSchemaVersion(), stored.getPayload());
  }

  private AuctionEvent read(UUID eventId, String typeName, int schemaVersion, String payload) {
    Class<? extends AuctionEvent> type =
        switch (typeName + " " + schemaVersion) {
          case AuctionScheduled.TYPE + " 1" -> AuctionScheduled.class;
          case AuctionStarted.TYPE + " 1" -> AuctionStarted.class;
          case BidPlaced.TYPE + " 1" -> BidPlaced.class;
          case AuctionEnded.TYPE + " 1" -> AuctionEnded.class;
          default ->
              throw new IllegalStateException(
                  "Event %s has unknown type %s, schema version %d"
                      .formatted(eventId, typeName, schemaVersion));
        };
    try {
      return objectMapper.readValue(payload, type);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Cannot read event " + eventId, e);
    }
  }
}
