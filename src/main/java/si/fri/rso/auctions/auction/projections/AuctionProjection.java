package si.fri.rso.auctions.auction.projections;

import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.UUID;
import si.fri.rso.auctions.auction.domain.ReserveState;
import si.fri.rso.auctions.auction.events.AuctionEnded;
import si.fri.rso.auctions.auction.events.AuctionEvent;
import si.fri.rso.auctions.auction.events.AuctionScheduled;
import si.fri.rso.auctions.auction.events.AuctionStarted;
import si.fri.rso.auctions.auction.events.BidPlaced;
import si.fri.rso.auctions.auction.persistence.AuctionBidRepository;
import si.fri.rso.auctions.auction.persistence.AuctionBidderRepository;
import si.fri.rso.auctions.auction.persistence.AuctionSummaryRepository;
import si.fri.rso.auctions.auction.persistence.models.AuctionBidEntity;
import si.fri.rso.auctions.auction.persistence.models.AuctionBidderEntity;
import si.fri.rso.auctions.auction.persistence.models.AuctionSummaryEntity;
import si.fri.rso.auctions.auction.persistence.models.AuctionSummaryStatus;

/**
 * Turns auction events into the read models (auction_summaries, auction_bids, auction_bidders). It is the only code
 * that writes them, and it uses nothing but the event, so the read models can always be rebuilt from the log.
 *
 * <p>It runs in the transaction that appends the event: what a request wrote is what the next request reads, and
 * the read models never lag behind the log. An event that was already applied (its version is not above the row's
 * last_event_version) is skipped.
 */
@ApplicationScoped
public class AuctionProjection {

  private final AuctionSummaryRepository summaries;
  private final AuctionBidRepository bids;
  private final AuctionBidderRepository bidders;

  public AuctionProjection(
      AuctionSummaryRepository summaries, AuctionBidRepository bids, AuctionBidderRepository bidders) {
    this.summaries = summaries;
    this.bids = bids;
    this.bidders = bidders;
  }

  /** Applies one event; the events of an auction must come in the order of their versions. */
  public void apply(AuctionEvent event, int version, Instant occurredAt) {
    AuctionSummaryEntity summary = summaries.findById(event.auctionId());
    if (summary != null && version <= summary.getLastEventVersion()) {
      return;
    }
    if (version != (summary == null ? 1 : summary.getLastEventVersion() + 1)) {
      throw new IllegalStateException(
          "Read model of auction %s is behind: event %d cannot be applied".formatted(event.auctionId(), version));
    }
    switch (event) {
      case AuctionScheduled e -> summary = scheduled(e, occurredAt);
      case AuctionStarted e -> summary.setStatus(AuctionSummaryStatus.ACTIVE);
      case BidPlaced e -> bidPlaced(summary, e, version, occurredAt);
      case AuctionEnded e -> {
        summary.setStatus(AuctionSummaryStatus.ENDED);
        summary.setOutcome(e.outcome());
      }
    }
    summary.setLastEventVersion(version);
    summary.setUpdatedAt(Instant.now());
    summaries.persist(summary);
  }

  private static AuctionSummaryEntity scheduled(AuctionScheduled event, Instant occurredAt) {
    AuctionSummaryEntity summary = new AuctionSummaryEntity();
    summary.setId(event.auctionId());
    summary.setItemId(event.itemId());
    summary.setTitle(event.title());
    summary.setStatus(
        event.startsAt().isAfter(occurredAt) ? AuctionSummaryStatus.SCHEDULED : AuctionSummaryStatus.ACTIVE);
    summary.setCurrentPrice(event.startingPrice());
    summary.setCurrency(event.currency());
    summary.setStartsAt(event.startsAt());
    summary.setEndsAt(event.endsAt());
    summary.setReserve(event.reservePrice() == null ? ReserveState.NONE : ReserveState.NOT_MET);
    return summary;
  }

  private void bidPlaced(AuctionSummaryEntity summary, BidPlaced event, int version, Instant occurredAt) {
    UUID auctionId = event.auctionId();
    boolean leading = event.bidderId().equals(event.leaderId());

    AuctionBidderEntity.Key bidderKey = new AuctionBidderEntity.Key(auctionId, event.bidderId());
    AuctionBidderEntity bidder = bidders.findById(bidderKey);
    if (bidder == null) {
      bidder = new AuctionBidderEntity(bidderKey, bidders.countBidders(auctionId) + 1);
    }
    bidder.setMaxAmount(event.maxAmount());
    bidder.setLastBidAt(occurredAt);
    bidders.persist(bidder);

    // A leader who only raised their maximum is not in the public history.
    if (event.bidCount() > summary.getBidCount()) {
      bids.persist(
          new AuctionBidEntity(
              new AuctionBidEntity.Key(auctionId, version),
              bidder.getBidderNumber(),
              leading ? event.price() : event.maxAmount(),
              event.price(),
              leading,
              occurredAt));
    }

    // Bids are accepted from startsAt on, also when nothing has recorded the start yet.
    summary.setStatus(AuctionSummaryStatus.ACTIVE);
    summary.setCurrentPrice(event.price());
    summary.setEndsAt(event.endsAt());
    summary.setBidCount(event.bidCount());
    summary.setLeaderId(event.leaderId());
    if (summary.getReserve() != ReserveState.NONE) {
      summary.setReserve(event.reserveMet() ? ReserveState.MET : ReserveState.NOT_MET);
    }
  }
}
