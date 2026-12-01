package si.fri.rso.auctions.auction.persistence.models;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Read model (CQRS query side) of one auction, for lists. It is not the source of truth: projections will rebuild
 * it from the auction events, so its id is the auction's id, never generated here. Exactly one projection writes a
 * row, so there is no optimistic-locking version; {@code lastEventVersion} instead records the aggregate version of
 * the last applied event, which lets the projection skip events it has already applied.
 */
@Entity
@Table(name = "auction_summaries")
public class AuctionSummaryEntity {

  @Id
  @Column(name = "id", nullable = false)
  private UUID id;

  @Column(name = "item_id", nullable = false)
  private UUID itemId;

  @Column(name = "title", nullable = false, length = 200)
  private String title;

  @Enumerated(EnumType.STRING)
  @Column(name = "status", nullable = false, length = 16)
  private AuctionSummaryStatus status;

  @Column(name = "current_price", nullable = false, precision = 12, scale = 2)
  private BigDecimal currentPrice;

  @Column(name = "currency", nullable = false, length = 3)
  private String currency;

  @Column(name = "ends_at", nullable = false)
  private Instant endsAt;

  @Column(name = "last_event_version", nullable = false)
  private long lastEventVersion;

  /** Wall-clock time of the last change to this row (not the event time). */
  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  public UUID getId() {
    return id;
  }

  public void setId(UUID id) {
    this.id = id;
  }

  public UUID getItemId() {
    return itemId;
  }

  public void setItemId(UUID itemId) {
    this.itemId = itemId;
  }

  public String getTitle() {
    return title;
  }

  public void setTitle(String title) {
    this.title = title;
  }

  public AuctionSummaryStatus getStatus() {
    return status;
  }

  public void setStatus(AuctionSummaryStatus status) {
    this.status = status;
  }

  public BigDecimal getCurrentPrice() {
    return currentPrice;
  }

  public void setCurrentPrice(BigDecimal currentPrice) {
    this.currentPrice = currentPrice;
  }

  public String getCurrency() {
    return currency;
  }

  public void setCurrency(String currency) {
    this.currency = currency;
  }

  public Instant getEndsAt() {
    return endsAt;
  }

  public void setEndsAt(Instant endsAt) {
    this.endsAt = endsAt;
  }

  public long getLastEventVersion() {
    return lastEventVersion;
  }

  public void setLastEventVersion(long lastEventVersion) {
    this.lastEventVersion = lastEventVersion;
  }

  public Instant getUpdatedAt() {
    return updatedAt;
  }

  public void setUpdatedAt(Instant updatedAt) {
    this.updatedAt = updatedAt;
  }
}
