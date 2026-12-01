package si.fri.rso.auctions.auction.persistence;

import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import io.quarkus.panache.common.Parameters;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;
import java.util.UUID;
import si.fri.rso.auctions.auction.persistence.models.AuctionSummaryEntity;
import si.fri.rso.auctions.auction.persistence.models.AuctionSummaryStatus;

/** Repository for {@link AuctionSummaryEntity}. */
@ApplicationScoped
public class AuctionSummaryRepository implements PanacheRepositoryBase<AuctionSummaryEntity, UUID> {

  /**
   * Returns all auctions: active ones first, then scheduled, ended and cancelled; within each status by end time
   * (soonest first) and id, so the order is deterministic.
   */
  public List<AuctionSummaryEntity> listAllForDisplay() {
    return list(
        "from AuctionSummaryEntity a order by"
            + " case when a.status = :active then 0 when a.status = :scheduled then 1"
            + " when a.status = :ended then 2 else 3 end, a.endsAt, a.id",
        Parameters.with("active", AuctionSummaryStatus.ACTIVE)
            .and("scheduled", AuctionSummaryStatus.SCHEDULED)
            .and("ended", AuctionSummaryStatus.ENDED));
  }
}
