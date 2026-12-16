package si.fri.rso.auctions.auction.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import si.fri.rso.auctions.auction.events.AuctionEvent;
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
   * first) fails on the unique (stream_id, version) when the transaction flushes.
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
    persist(entity);
    return entity;
  }

  /** All events of one auction, oldest first. */
  public List<AuctionEventEntity> stream(UUID streamId) {
    return list("streamId = ?1 order by version", streamId);
  }
}
