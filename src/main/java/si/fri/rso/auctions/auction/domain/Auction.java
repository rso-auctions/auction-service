package si.fri.rso.auctions.auction.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import si.fri.rso.auctions.auction.events.AuctionEvent;
import si.fri.rso.auctions.auction.events.AuctionScheduled;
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
      case BidPlaced e -> {
        price = e.price();
        leaderId = e.leaderId();
        if (e.bidderId().equals(e.leaderId())) {
          leaderMax = e.maxAmount();
        }
        endsAt = e.endsAt();
        bidCount = e.bidCount();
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
    if (now.isBefore(startsAt) || !now.isBefore(endsAt)) {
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

  private Instant extendedEnd(Duration softClose, Instant now) {
    Instant earliestEnd = now.plus(softClose);
    return earliestEnd.isAfter(endsAt) ? earliestEnd : endsAt;
  }

  public UUID id() {
    return id;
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
