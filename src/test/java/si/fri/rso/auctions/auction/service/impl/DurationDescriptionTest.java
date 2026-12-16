package si.fri.rso.auctions.auction.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class DurationDescriptionTest {

  @Test
  void namesLimitsInTheLargestWholeUnit() {
    assertEquals("14 days", AuctionCommandServiceImpl.describe(Duration.ofDays(14)));
    assertEquals("1 hour", AuctionCommandServiceImpl.describe(Duration.ofHours(1)));
    assertEquals("36 hours", AuctionCommandServiceImpl.describe(Duration.ofHours(36)));
    assertEquals("30 minutes", AuctionCommandServiceImpl.describe(Duration.ofMinutes(30)));
    assertEquals("90 minutes", AuctionCommandServiceImpl.describe(Duration.ofMinutes(90)));
  }
}
