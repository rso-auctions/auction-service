package si.fri.rso.auctions.auction.persistence;

import io.quarkus.hibernate.orm.panache.PanacheQuery;
import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import io.quarkus.panache.common.Parameters;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.UUID;
import si.fri.rso.auctions.auction.persistence.models.AuctionSummaryEntity;
import si.fri.rso.auctions.auction.persistence.models.AuctionSummaryStatus;

/** Repository for {@link AuctionSummaryEntity}. */
@ApplicationScoped
public class AuctionSummaryRepository implements PanacheRepositoryBase<AuctionSummaryEntity, UUID> {

  /**
   * Auctions in the order of the list: active first, then scheduled, each soonest end first; then ended and
   * cancelled, the latest end first, because old ones interest nobody. The id last makes the order, and so the pages,
   * unambiguous.
   *
   * @param status only this status, or {@code null} for all
   * @param itemId only this item, or {@code null} for all
   */
  public PanacheQuery<AuctionSummaryEntity> findForDisplay(AuctionSummaryStatus status, UUID itemId) {
    StringBuilder where = new StringBuilder("1 = 1");
    Parameters parameters =
        Parameters.with("active", AuctionSummaryStatus.ACTIVE)
            .and("scheduled", AuctionSummaryStatus.SCHEDULED)
            .and("ended", AuctionSummaryStatus.ENDED);
    if (status != null) {
      where.append(" and a.status = :status");
      parameters.and("status", status);
    }
    if (itemId != null) {
      where.append(" and a.itemId = :itemId");
      parameters.and("itemId", itemId);
    }
    return find(
        "from AuctionSummaryEntity a where "
            + where
            + " order by case when a.status = :active then 0 when a.status = :scheduled then 1"
            + " when a.status = :ended then 2 else 3 end,"
            + " case when a.status in (:active, :scheduled) then a.endsAt end, a.endsAt desc, a.id",
        parameters);
  }
}
