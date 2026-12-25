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
 * Read model: one line of an auction's public bid history. Bidders appear only as numbers (1 for the first bidder of
 * the auction), and {@code amount} never gives away a maximum that is still in play.
 */
@Entity
@Table(name = "auction_bids")
public class AuctionBidEntity {

  /** The auction and the version of its BidPlaced event. */
  @Embeddable
  public record Key(
      @Column(name = "auction_id", nullable = false) UUID auctionId,
      @Column(name = "version", nullable = false) int version)
      implements Serializable {}

  @EmbeddedId private Key key;

  @Column(name = "bidder_number", nullable = false)
  private int bidderNumber;

  /** The bidder's maximum if it was beaten at once, otherwise the price they now lead at. */
  @Column(name = "amount", nullable = false, precision = 12, scale = 2)
  private BigDecimal amount;

  /** Current price after the bid. */
  @Column(name = "price", nullable = false, precision = 12, scale = 2)
  private BigDecimal price;

  /** Whether this bidder led after the bid. */
  @Column(name = "took_lead", nullable = false)
  private boolean leading;

  @Column(name = "placed_at", nullable = false)
  private Instant placedAt;

  protected AuctionBidEntity() {}

  public AuctionBidEntity(
      Key key, int bidderNumber, BigDecimal amount, BigDecimal price, boolean leading, Instant placedAt) {
    this.key = key;
    this.bidderNumber = bidderNumber;
    this.amount = amount;
    this.price = price;
    this.leading = leading;
    this.placedAt = placedAt;
  }

  public Key getKey() {
    return key;
  }

  public int getBidderNumber() {
    return bidderNumber;
  }

  public BigDecimal getAmount() {
    return amount;
  }

  public BigDecimal getPrice() {
    return price;
  }

  public boolean isLeading() {
    return leading;
  }

  public Instant getPlacedAt() {
    return placedAt;
  }
}
