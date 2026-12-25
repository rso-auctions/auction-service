package si.fri.rso.auctions.auction.persistence.models;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Read model: where one bidder stands in one auction. Holds the bidder's hidden maximum, so it is only ever shown to
 * that bidder.
 */
@Entity
@Table(name = "auction_bidders")
public class AuctionBidderEntity {

  @Embeddable
  public record Key(
      @Column(name = "auction_id", nullable = false) UUID auctionId,
      @Column(name = "bidder_id", nullable = false, length = 64) String bidderId)
      implements Serializable {}

  @EmbeddedId private Key key;

  /** The bidder's number in the public history: 1 for the first bidder of the auction. */
  @Column(name = "bidder_number", nullable = false)
  private int bidderNumber;

  @Column(name = "max_amount", nullable = false, precision = 12, scale = 2)
  private BigDecimal maxAmount;

  @Column(name = "last_bid_at", nullable = false)
  private Instant lastBidAt;

  protected AuctionBidderEntity() {}

  public AuctionBidderEntity(Key key, int bidderNumber) {
    this.key = key;
    this.bidderNumber = bidderNumber;
  }

  public Key getKey() {
    return key;
  }

  public int getBidderNumber() {
    return bidderNumber;
  }

  public BigDecimal getMaxAmount() {
    return maxAmount;
  }

  public void setMaxAmount(BigDecimal maxAmount) {
    this.maxAmount = maxAmount;
  }

  public Instant getLastBidAt() {
    return lastBidAt;
  }

  public void setLastBidAt(Instant lastBidAt) {
    this.lastBidAt = lastBidAt;
  }
}
