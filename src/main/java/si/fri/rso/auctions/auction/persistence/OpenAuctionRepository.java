package si.fri.rso.auctions.auction.persistence;

import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.hibernate.Timeouts;
import org.hibernate.jpa.SpecHints;
import si.fri.rso.auctions.auction.persistence.models.OpenAuctionEntity;

/** Repository for {@link OpenAuctionEntity}. */
@ApplicationScoped
public class OpenAuctionRepository implements PanacheRepositoryBase<OpenAuctionEntity, UUID> {

  /** Auctions whose start or end may have come, the longest due first. */
  public List<UUID> dueIds(Instant now, int limit) {
    return find("dueAt <= ?1 order by dueAt, itemId", now).page(0, limit).stream()
        .map(OpenAuctionEntity::getAuctionId)
        .toList();
  }

  /**
   * Locks an open auction until the transaction ends (for update skip locked).
   *
   * @return {@code null} if it is no longer due, or another transaction holds it
   */
  public OpenAuctionEntity lockDue(UUID auctionId, Instant now) {
    return find("auctionId = ?1 and dueAt <= ?2", auctionId, now)
        .withLock(LockModeType.PESSIMISTIC_WRITE)
        .withHint(SpecHints.HINT_SPEC_LOCK_TIMEOUT, Timeouts.SKIP_LOCKED_MILLI)
        .firstResult();
  }
}
