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
 * auction ends or is cancelled.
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

  protected OpenAuctionEntity() {}

  public OpenAuctionEntity(UUID itemId, UUID auctionId, Instant createdAt) {
    this.itemId = itemId;
    this.auctionId = auctionId;
    this.createdAt = createdAt;
  }

  public UUID getItemId() {
    return itemId;
  }

  public UUID getAuctionId() {
    return auctionId;
  }
}
