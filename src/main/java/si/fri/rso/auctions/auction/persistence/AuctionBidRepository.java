package si.fri.rso.auctions.auction.persistence;

import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;
import java.util.UUID;
import si.fri.rso.auctions.auction.persistence.models.AuctionBidEntity;

/** Repository for {@link AuctionBidEntity}. */
@ApplicationScoped
public class AuctionBidRepository implements PanacheRepositoryBase<AuctionBidEntity, AuctionBidEntity.Key> {

  /** The latest bids of an auction, newest first. */
  public List<AuctionBidEntity> latest(UUID auctionId, int limit) {
    return find("key.auctionId = ?1 order by key.version desc", auctionId).page(0, limit).list();
  }
}
