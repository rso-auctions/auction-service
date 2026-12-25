package si.fri.rso.auctions.auction.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import si.fri.rso.auctions.auction.events.AuctionEnded;
import si.fri.rso.auctions.auction.events.AuctionEnded.Outcome;
import si.fri.rso.auctions.auction.events.AuctionEvent;
import si.fri.rso.auctions.auction.events.AuctionScheduled;
import si.fri.rso.auctions.auction.events.AuctionStarted;
import si.fri.rso.auctions.auction.events.BidPlaced;
import si.fri.rso.auctions.auction.exceptions.AuctionNotActiveException;
import si.fri.rso.auctions.auction.exceptions.BidTooLowException;
import si.fri.rso.auctions.auction.exceptions.OwnAuctionException;
import si.fri.rso.auctions.auction.rules.AuctionRules;

/**
 * One auction as the write side sees it (the aggregate of event sourcing): its state is nothing but its events
 * applied in order. A command checks the rules against that state and returns the event to append; it changes
 * nothing itself, {@link #apply} does. No database, clock or configuration in here: callers pass them in.
 *
 * <p>Bidding is by proxy: a bidder names the most they would pay, and the price rises only as far as needed to beat
 * the others by one increment.
 */
public final class Auction {

  private UUID id;
  private String tenantId;
  private UUID itemId;
  private String sellerId;
  private BigDecimal reservePrice;
  private Instant startsAt;
  private Instant endsAt;

  private BigDecimal price;
  private String leaderId;
  private BigDecimal leaderMax;
  private int bidCount;

  private boolean started;
  private boolean ended;
  private boolean sold;

  /** Number of events applied: the version of the last one. */
  private int version;

  private Auction() {}

  /** Rebuilds an auction from its events, oldest first. */
  public static Auction from(List<? extends AuctionEvent> events) {
    if (events.isEmpty() || !(events.getFirst() instanceof AuctionScheduled)) {
      throw new IllegalArgumentException("an auction's stream starts with AuctionScheduled");
    }
    Auction auction = new Auction();
    events.forEach(auction::apply);
    return auction;
  }

  /** Rebuilds an auction from its saved state; events after it are applied by the caller. */
  public static Auction from(AuctionSnapshot snapshot) {
    Auction auction = new Auction();
    auction.version = snapshot.version();
    auction.id = snapshot.id();
    auction.tenantId = snapshot.tenantId();
    auction.itemId = snapshot.itemId();
    auction.sellerId = snapshot.sellerId();
    auction.reservePrice = snapshot.reservePrice();
    auction.startsAt = snapshot.startsAt();
    auction.endsAt = snapshot.endsAt();
    auction.price = snapshot.price();
    auction.leaderId = snapshot.leaderId();
    auction.leaderMax = snapshot.leaderMax();
    auction.bidCount = snapshot.bidCount();
    auction.started = snapshot.started();
    auction.ended = snapshot.ended();
    auction.sold = snapshot.sold();
    return auction;
  }

  /** The current state, to be saved. */
  public AuctionSnapshot snapshot() {
    return new AuctionSnapshot(
        version,
        id,
        tenantId,
        itemId,
        sellerId,
        reservePrice,
        startsAt,
        endsAt,
        price,
        leaderId,
        leaderMax,
        bidCount,
        started,
        ended,
        sold);
  }

  /** Changes of this method must raise {@link AuctionSnapshot#SCHEMA_VERSION}. */
  public void apply(AuctionEvent event) {
    switch (event) {
      case AuctionScheduled e -> {
        id = e.auctionId();
        tenantId = e.tenantId();
        itemId = e.itemId();
        sellerId = e.sellerId();
        reservePrice = e.reservePrice();
        startsAt = e.startsAt();
        endsAt = e.endsAt();
        price = e.startingPrice();
      }
      case AuctionStarted e -> started = true;
      case BidPlaced e -> {
        price = e.price();
        leaderId = e.leaderId();
        if (e.bidderId().equals(e.leaderId())) {
          leaderMax = e.maxAmount();
        }
        endsAt = e.endsAt();
        bidCount = e.bidCount();
      }
      case AuctionEnded e -> {
        ended = true;
        sold = e.outcome() == Outcome.SOLD;
      }
    }
    version++;
  }

  /**
   * A bid with the given maximum. Between two bidders the higher maximum leads, at one increment above the lower one
   * (never above its own maximum); with equal maximums the earlier one keeps the lead. A maximum that reaches the
   * hidden reserve lifts the price to it. A visible bid in the last moments extends the auction (soft close).
   */
  public BidPlaced bid(String bidderId, BigDecimal maxAmount, AuctionRules rules, Instant now) {
    // The clock decides, not a status set by a scheduler that may run late.
    if (ended || now.isBefore(startsAt) || !now.isBefore(endsAt)) {
      throw new AuctionNotActiveException();
    }
    if (bidderId.equals(sellerId)) {
      throw new OwnAuctionException();
    }
    boolean ownLead = bidderId.equals(leaderId);
    if (ownLead) {
      if (maxAmount.compareTo(leaderMax) <= 0) {
        throw BidTooLowException.notAboveOwnMaximum(leaderMax);
      }
    } else {
      BigDecimal minimum = rules.minimumBid(price, bidCount);
      if (maxAmount.compareTo(minimum) < 0) {
        throw BidTooLowException.belowMinimum(minimum);
      }
    }

    String newLeader = bidderId;
    BigDecimal newLeaderMax = maxAmount;
    BigDecimal newPrice = price;
    if (leaderId != null && !ownLead) {
      if (maxAmount.compareTo(leaderMax) > 0) {
        newPrice = maxAmount.min(leaderMax.add(rules.stepFor(leaderMax)));
      } else {
        newLeader = leaderId;
        newLeaderMax = leaderMax;
        newPrice = leaderMax.min(maxAmount.add(rules.stepFor(maxAmount)));
      }
    }
    boolean reserveMet = reservePrice != null && newLeaderMax.compareTo(reservePrice) >= 0;
    if (reserveMet) {
      newPrice = newPrice.max(reservePrice);
    }
    // A leader who only raises their maximum changes nothing the others can see, and must not reveal it either.
    boolean visible = !newLeader.equals(leaderId) || newPrice.compareTo(price) != 0;

    return new BidPlaced(
        id,
        tenantId,
        itemId,
        bidderId,
        maxAmount,
        newPrice.setScale(2),
        newLeader,
        reserveMet,
        visible ? extendedEnd(rules.softClose(), now) : endsAt,
        visible ? bidCount + 1 : bidCount);
  }

  /** The start, if its time has come and it is not recorded yet. */
  public Optional<AuctionStarted> start(Instant now) {
    if (started || ended || now.isBefore(startsAt)) {
      return Optional.empty();
    }
    return Optional.of(new AuctionStarted(id, tenantId, itemId, startsAt, endsAt));
  }

  /** The end with its outcome, if its time has come (after any soft-close extension) and it is not recorded yet. */
  public Optional<AuctionEnded> end(Instant now) {
    if (ended || now.isBefore(endsAt)) {
      return Optional.empty();
    }
    Outcome outcome =
        leaderId == null
            ? Outcome.NO_BIDS
            : reserve() == ReserveState.NOT_MET ? Outcome.RESERVE_NOT_MET : Outcome.SOLD;
    boolean sold = outcome == Outcome.SOLD;
    return Optional.of(
        new AuctionEnded(
            id, tenantId, itemId, outcome, sold ? leaderId : null, sold ? price : null, bidCount, endsAt));
  }

  /** When something happens next without a bid: the start, then the end; {@code null} once it is over. */
  public Instant nextDueAt() {
    if (ended) {
      return null;
    }
    return started ? endsAt : startsAt;
  }

  private Instant extendedEnd(Duration softClose, Instant now) {
    Instant earliestEnd = now.plus(softClose);
    return earliestEnd.isAfter(endsAt) ? earliestEnd : endsAt;
  }

  public UUID id() {
    return id;
  }

  public boolean isEnded() {
    return ended;
  }

  public boolean isSold() {
    return sold;
  }

  public Instant endsAt() {
    return endsAt;
  }

  public BigDecimal price() {
    return price;
  }

  /** Bidder who leads, or {@code null} without bids. */
  public String leaderId() {
    return leaderId;
  }

  public BigDecimal leaderMax() {
    return leaderMax;
  }

  public int bidCount() {
    return bidCount;
  }

  public int version() {
    return version;
  }

  public ReserveState reserve() {
    if (reservePrice == null) {
      return ReserveState.NONE;
    }
    return leaderMax != null && leaderMax.compareTo(reservePrice) >= 0 ? ReserveState.MET : ReserveState.NOT_MET;
  }
}
