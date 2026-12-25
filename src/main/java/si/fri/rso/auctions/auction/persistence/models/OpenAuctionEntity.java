package si.fri.rso.auctions.auction.persistence.models;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * An item with a scheduled or running auction (table open_auctions). The primary key on the item makes a second
 * auction of the same item fail in the database, even when two requests check at the same moment. Removed when the
 * auction ends without a sale; the row of a sold item stays.
 */
@Entity
@Table(name = "open_auctions")
public class OpenAuctionEntity {

  @Id
  @Column(name = "item_id", nullable = false, updatable = false)
  private UUID itemId;

  @Column(name = "auction_id", nullable = false, updatable = false)
  private UUID auctionId;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  /** When AuctionLifecycle looks at the auction next: its start, then its planned end (a bid may have moved it). Null: sold. */
  @Column(name = "due_at")
  private Instant dueAt;

  protected OpenAuctionEntity() {}

  public OpenAuctionEntity(UUID itemId, UUID auctionId, Instant createdAt, Instant dueAt) {
    this.itemId = itemId;
    this.auctionId = auctionId;
    this.createdAt = createdAt;
    this.dueAt = dueAt;
  }

  public UUID getItemId() {
    return itemId;
  }

  public UUID getAuctionId() {
    return auctionId;
  }

  /** Whether the item was sold in this auction, so it can never be auctioned again. */
  public boolean isSold() {
    return dueAt == null;
  }

  public void setDueAt(Instant dueAt) {
    this.dueAt = dueAt;
  }
}
