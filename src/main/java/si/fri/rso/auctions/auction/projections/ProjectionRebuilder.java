package si.fri.rso.auctions.auction.projections;

import io.quarkus.narayana.jta.QuarkusTransaction;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;
import si.fri.rso.auctions.auction.lib.dto.ProjectionRebuild;
import si.fri.rso.auctions.auction.persistence.AuctionBidRepository;
import si.fri.rso.auctions.auction.persistence.AuctionBidderRepository;
import si.fri.rso.auctions.auction.persistence.AuctionEventRepository;
import si.fri.rso.auctions.auction.persistence.AuctionSummaryRepository;
import si.fri.rso.auctions.auction.persistence.models.AuctionEventEntity;

/**
 * Deletes the read models of the current tenant and builds them again by replaying its event log through {@link
 * AuctionProjection}, the same code that applies new events.
 *
 * <p>All of it is one transaction, so readers see the old read models until the new ones are complete, and a replay
 * that fails changes nothing. New events of the tenant (bids, new auctions, starts, ends) wait until it is over. It has
 * the default transaction timeout (60 s), the same as the bids that wait for it.
 */
@ApplicationScoped
public class ProjectionRebuilder {

  private static final Logger LOG = Logger.getLogger(ProjectionRebuilder.class);

  private final EntityManager entityManager;
  private final AuctionEventRepository events;
  private final AuctionSummaryRepository summaries;
  private final AuctionBidRepository bids;
  private final AuctionBidderRepository bidders;
  private final AuctionProjection projection;
  private final int batchSize;

  public ProjectionRebuilder(
      EntityManager entityManager,
      AuctionEventRepository events,
      AuctionSummaryRepository summaries,
      AuctionBidRepository bids,
      AuctionBidderRepository bidders,
      AuctionProjection projection,
      @ConfigProperty(name = "rso.events.replay-batch") int batchSize) {
    this.entityManager = entityManager;
    this.events = events;
    this.summaries = summaries;
    this.bids = bids;
    this.bidders = bidders;
    this.projection = projection;
    this.batchSize = batchSize;
  }

  public ProjectionRebuild rebuild() {
    Instant start = Instant.now();
    ProjectionRebuild result = QuarkusTransaction.requiringNew().call(() -> replay(start));
    LOG.infof(
        "Read models rebuilt from %d events: %d auctions in %d ms",
        result.events(), result.auctions(), result.durationMs());
    return result;
  }

  private ProjectionRebuild replay(Instant start) {
    // Waits for transactions that are appending, then holds back new ones; reading goes on. Without it, an event
    // appended meanwhile could be missing from the new read models. It also keeps out a second rebuild.
    entityManager.createNativeQuery("lock table auction_events in share row exclusive mode").executeUpdate();
    // Snapshots too: after a correction in the events they would still hold the old state, and bids start from them.
    entityManager.createNativeQuery("delete from auction_snapshots").executeUpdate();
    bids.deleteAll();
    bidders.deleteAll();
    summaries.deleteAll();

    long replayed = 0;
    long position = 0;
    List<AuctionEventEntity> batch;
    while (!(batch = events.after(position, batchSize)).isEmpty()) {
      for (AuctionEventEntity stored : batch) {
        projection.apply(events.read(stored), stored.getVersion(), stored.getOccurredAt());
      }
      position = batch.getLast().getPosition();
      replayed += batch.size();
      entityManager.flush();
      entityManager.clear();
    }
    return new ProjectionRebuild(replayed, summaries.count(), Duration.between(start, Instant.now()).toMillis());
  }
}
