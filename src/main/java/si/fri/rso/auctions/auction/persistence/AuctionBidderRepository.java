package si.fri.rso.auctions.auction.persistence;

import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;
import java.util.UUID;
import si.fri.rso.auctions.auction.persistence.models.AuctionBidderEntity;

/** Repository for {@link AuctionBidderEntity}. */
@ApplicationScoped
public class AuctionBidderRepository
    implements PanacheRepositoryBase<AuctionBidderEntity, AuctionBidderEntity.Key> {

  public int countBidders(UUID auctionId) {
    return Math.toIntExact(count("key.auctionId", auctionId));
  }

  /** The auctions a bidder has bid on, the latest bid first. */
  public List<AuctionBidderEntity> latestOf(String bidderId, int limit) {
    return find("key.bidderId = ?1 order by lastBidAt desc, key.auctionId", bidderId).page(0, limit).list();
  }
}
