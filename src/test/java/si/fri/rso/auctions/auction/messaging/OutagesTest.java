package si.fri.rso.auctions.auction.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class OutagesTest {

  private static final Instant START = Instant.parse("2026-12-25T12:00:00Z");

  private final Outages outages = new Outages();

  @Test
  void aLineAtOnceThenAfterTwoMinutesAndEveryMinute() {
    assertEquals(Optional.of(Duration.ZERO), failedAfter(0));
    assertEquals(Optional.empty(), failedAfter(1));
    assertEquals(Optional.empty(), failedAfter(119));
    assertEquals(Optional.of(Duration.ofSeconds(120)), failedAfter(120));
    assertEquals(Optional.empty(), failedAfter(179));
    assertEquals(Optional.of(Duration.ofSeconds(180)), failedAfter(180));
  }

  @Test
  void twoShortOutagesAreNotOneLastingOne() {
    failedAfter(0);
    assertTrue(outages.recovered("avto"));
    assertFalse(outages.recovered("avto"));
    assertEquals(Optional.of(Duration.ZERO), failedAfter(100));
    assertEquals(Optional.empty(), failedAfter(130));
  }

  private Optional<Duration> failedAfter(long seconds) {
    return outages.failed("avto", START.plusSeconds(seconds));
  }
}
