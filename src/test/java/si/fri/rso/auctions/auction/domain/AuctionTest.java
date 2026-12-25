package si.fri.rso.auctions.auction.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import si.fri.rso.auctions.auction.events.AuctionEvent;
import si.fri.rso.auctions.auction.events.AuctionScheduled;
import si.fri.rso.auctions.auction.events.BidPlaced;
import si.fri.rso.auctions.auction.exceptions.AuctionNotActiveException;
import si.fri.rso.auctions.auction.exceptions.BidTooLowException;
import si.fri.rso.auctions.auction.exceptions.OwnAuctionException;
import si.fri.rso.auctions.auction.rules.AuctionRules;
import si.fri.rso.auctions.auction.rules.BidIncrement;

/** The bidding rules, without a database: events in, one event out. */
class AuctionTest {

  private static final Instant START = Instant.parse("2026-12-20T18:00:00Z");
  private static final Instant END = Instant.parse("2026-12-27T18:00:00Z");
  private static final Instant DURING = START.plus(Duration.ofDays(1));

  /** Step 1 below 100, 5 from 100, 10 from 1000. */
  private static final AuctionRules RULES = rules(Duration.ofMinutes(2), "0:1", "100:5", "1000:10");

  private final List<AuctionEvent> events = new ArrayList<>();
  private Auction auction;

  private static AuctionRules rules(Duration softClose, String... increments) {
    return new AuctionRules(
        Duration.ofHours(1),
        Duration.ofDays(14),
        Duration.ofDays(30),
        softClose,
        true,
        List.of(increments).stream()
            .map(i -> i.split(":"))
            .map(i -> new BidIncrement(new BigDecimal(i[0]), new BigDecimal(i[1])))
            .toList());
  }

  private void scheduled(String startingPrice, String reservePrice) {
    events.add(
        new AuctionScheduled(
            UUID.randomUUID(),
            "avto",
            UUID.randomUUID(),
            "seller",
            "Golf",
            "VEHICLES",
            null,
            new BigDecimal(startingPrice),
            reservePrice == null ? null : new BigDecimal(reservePrice),
            "EUR",
            START,
            END));
    auction = Auction.from(events);
  }

  private BidPlaced bid(String bidder, String max) {
    return bid(bidder, max, DURING);
  }

  private BidPlaced bid(String bidder, String max, Instant at) {
    BidPlaced event = auction.bid(bidder, new BigDecimal(max), RULES, at);
    auction.apply(event);
    events.add(event);
    return event;
  }

  private void assertState(String price, String leader, int bidCount) {
    assertEquals(new BigDecimal(price), auction.price());
    assertEquals(leader, auction.leaderId());
    assertEquals(bidCount, auction.bidCount());
  }

  @Test
  void firstBidLeadsAtTheStartingPrice() {
    scheduled("50.00", null);

    bid("ana", "80.00");

    assertState("50.00", "ana", 1);
    assertEquals(new BigDecimal("80.00"), auction.leaderMax());
  }

  @Test
  void higherMaximumTakesTheLeadOneStepAboveTheLowerOne() {
    scheduled("50.00", null);
    bid("ana", "80.00");

    bid("bor", "200.00");

    assertState("81.00", "bor", 2);
  }

  @Test
  void lowerMaximumOnlyRaisesThePrice() {
    scheduled("50.00", null);
    bid("ana", "300.00");

    BidPlaced event = bid("bor", "120.00");

    assertState("125.00", "ana", 2);
    assertEquals("bor", event.bidderId());
    assertEquals(new BigDecimal("300.00"), auction.leaderMax());
  }

  @Test
  void priceNeverGoesAboveTheLeadersMaximum() {
    scheduled("50.00", null);
    bid("ana", "102.00");

    bid("bor", "100.00"); // one step (5) above 100 would be 105
    assertState("102.00", "ana", 2);

    bid("bor", "107.00"); // the minimum; one step above ana's 102 is 107 as well
    assertState("107.00", "bor", 3);

    bid("ana", "113.00"); // one step above bor's 107 is 112
    assertState("112.00", "ana", 4);
  }

  @Test
  void equalMaximumsLeaveTheLeadToTheEarlierBid() {
    scheduled("50.00", null);
    bid("ana", "80.00");

    bid("bor", "80.00");

    assertState("80.00", "ana", 2);
  }

  @Test
  void leaderRaisesTheirMaximumWithoutAnyoneSeeingIt() {
    scheduled("50.00", null);
    bid("ana", "80.00");

    BidPlaced event = bid("ana", "500.00", END.minusSeconds(10));

    assertState("50.00", "ana", 1);
    assertEquals(new BigDecimal("500.00"), auction.leaderMax());
    assertEquals(END, event.endsAt(), "an invisible change does not extend the auction either");
    assertThrows(BidTooLowException.class, () -> bid("ana", "500.00"));
  }

  @Test
  void bidMustReachTheMinimum() {
    scheduled("99.00", null);
    assertThrows(BidTooLowException.class, () -> bid("ana", "98.99"));
    bid("ana", "99.00");
    assertState("99.00", "ana", 1);

    BidTooLowException tooLow = assertThrows(BidTooLowException.class, () -> bid("bor", "99.99"));

    assertEquals("The bid must be at least 100.00.", tooLow.getMessage());
    bid("bor", "100.00");
    assertState("100.00", "bor", 2);
  }

  @Test
  void reachingTheReserveLiftsThePriceToIt() {
    scheduled("50.00", "150.00");
    assertFalse(bid("ana", "120.00").reserveMet());
    assertState("50.00", "ana", 1);
    assertEquals(ReserveState.NOT_MET, auction.reserve());

    BidPlaced raised = bid("ana", "160.00");

    assertTrue(raised.reserveMet());
    assertState("150.00", "ana", 2);
    assertEquals(ReserveState.MET, auction.reserve());

    bid("bor", "400.00");
    assertState("165.00", "bor", 3);
  }

  @Test
  void lateBidExtendsTheAuction() {
    scheduled("50.00", null);
    bid("ana", "80.00", END.minus(Duration.ofMinutes(5)));
    assertEquals(END, auction.endsAt());

    Instant late = END.minusSeconds(30);
    bid("bor", "200.00", late);
    assertEquals(late.plus(Duration.ofMinutes(2)), auction.endsAt());

    // Still open after the planned end, and extended again.
    bid("ana", "300.00", END.plusSeconds(60));
    assertEquals(END.plusSeconds(180), auction.endsAt());
  }

  @Test
  void bidsOnlyBetweenStartAndEnd() {
    scheduled("50.00", null);

    assertThrows(AuctionNotActiveException.class, () -> bid("ana", "80.00", START.minusMillis(1)));
    assertThrows(AuctionNotActiveException.class, () -> bid("ana", "80.00", END));
    bid("ana", "80.00", START);
  }

  @Test
  void sellerCannotBid() {
    scheduled("50.00", null);

    assertThrows(OwnAuctionException.class, () -> bid("seller", "80.00"));
  }

  @Test
  void eventsRebuildTheSameStateWhateverTheRulesAreNow() {
    scheduled("50.00", "150.00");
    bid("ana", "120.00");
    bid("bor", "200.00");
    bid("ana", "180.00", END.minusSeconds(5));

    Auction rebuilt = Auction.from(events);

    assertEquals(auction.price(), rebuilt.price());
    assertEquals(auction.leaderId(), rebuilt.leaderId());
    assertEquals(auction.leaderMax(), rebuilt.leaderMax());
    assertEquals(auction.endsAt(), rebuilt.endsAt());
    assertEquals(4, rebuilt.version());
    // The next bid uses the rules of its own moment.
    BidPlaced next = rebuilt.bid("cene", new BigDecimal("900.00"), rules(Duration.ZERO, "0:50"), END);
    assertEquals(new BigDecimal("250.00"), next.price());
  }
}
