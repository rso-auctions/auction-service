package si.fri.rso.auctions.auction.persistence.models;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One stored event of an auction stream (table auction_events). Written once, never changed; only EventRelay sets
 * the column published_at, which this entity does not map.
 */
@Entity
@Table(name = "auction_events")
public class AuctionEventEntity {

  /** Order of all events of the tenant, set by the database. */
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  @Column(name = "position", nullable = false, updatable = false)
  private Long position;

  /** Unique id of the event, for consumers that must process each event once. */
  @Column(name = "event_id", nullable = false, updatable = false)
  private UUID eventId;

  /** The auction's id. */
  @Column(name = "stream_id", nullable = false, updatable = false)
  private UUID streamId;

  /** 1 for the first event of the stream, then without gaps. */
  @Column(name = "version", nullable = false, updatable = false)
  private int version;

  @Column(name = "type", nullable = false, updatable = false, length = 64)
  private String type;

  @Column(name = "schema_version", nullable = false, updatable = false)
  private int schemaVersion;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "payload", nullable = false, updatable = false, columnDefinition = "jsonb")
  private String payload;

  @Column(name = "occurred_at", nullable = false, updatable = false)
  private Instant occurredAt;

  protected AuctionEventEntity() {}

  public AuctionEventEntity(
      UUID eventId, UUID streamId, int version, String type, int schemaVersion, String payload, Instant occurredAt) {
    this.eventId = eventId;
    this.streamId = streamId;
    this.version = version;
    this.type = type;
    this.schemaVersion = schemaVersion;
    this.payload = payload;
    this.occurredAt = occurredAt;
  }

  public Long getPosition() {
    return position;
  }

  public UUID getEventId() {
    return eventId;
  }

  public UUID getStreamId() {
    return streamId;
  }

  public int getVersion() {
    return version;
  }

  public String getType() {
    return type;
  }

  public int getSchemaVersion() {
    return schemaVersion;
  }

  public String getPayload() {
    return payload;
  }

  public Instant getOccurredAt() {
    return occurredAt;
  }
}
