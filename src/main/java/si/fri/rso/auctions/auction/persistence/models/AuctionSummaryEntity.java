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
import si.fri.rso.auctions.auction.domain.ReserveState;
import si.fri.rso.auctions.auction.events.AuctionEnded;

/**
 * Read model (CQRS query side) of one auction, for lists. It is not the source of truth: AuctionProjection
 * builds it from the auction events, so its id is the auction's id, never generated here. Only that projection writes a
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

  @Column(name = "starts_at", nullable = false)
  private Instant startsAt;

  @Column(name = "ends_at", nullable = false)
  private Instant endsAt;

  /** How it ended, or {@code null} while it has not. */
  @Enumerated(EnumType.STRING)
  @Column(name = "outcome", length = 16)
  private AuctionEnded.Outcome outcome;

  /** Bids everyone can see. */
  @Column(name = "bid_count", nullable = false)
  private int bidCount;

  @Enumerated(EnumType.STRING)
  @Column(name = "reserve", nullable = false, length = 8)
  private ReserveState reserve;

  /** Keycloak id of the leading bidder, or {@code null} without bids. Not shown to others. */
  @Column(name = "leader_id", length = 64)
  private String leaderId;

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

  public Instant getStartsAt() {
    return startsAt;
  }

  public void setStartsAt(Instant startsAt) {
    this.startsAt = startsAt;
  }

  public Instant getEndsAt() {
    return endsAt;
  }

  public void setEndsAt(Instant endsAt) {
    this.endsAt = endsAt;
  }

  public AuctionEnded.Outcome getOutcome() {
    return outcome;
  }

  public void setOutcome(AuctionEnded.Outcome outcome) {
    this.outcome = outcome;
  }

  public int getBidCount() {
    return bidCount;
  }

  public void setBidCount(int bidCount) {
    this.bidCount = bidCount;
  }

  public ReserveState getReserve() {
    return reserve;
  }

  public void setReserve(ReserveState reserve) {
    this.reserve = reserve;
  }

  public String getLeaderId() {
    return leaderId;
  }

  public void setLeaderId(String leaderId) {
    this.leaderId = leaderId;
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
