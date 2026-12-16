package si.fri.rso.auctions.auction.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import si.fri.rso.auctions.auction.support.RulesFiles;

@QuarkusTest
class RulesRegistryTest {

  private static final String VALID =
      """
      logLevel: debug
      defaults:
        maxDuration: 7d
        bidIncrements:
          - {from: 0, step: 2}
          - {from: 500, step: 20}
      tenants:
        tech:
          minDuration: 30m
          scheduling: false
      """;

  @Inject RulesRegistry registry;

  @BeforeEach
  @AfterEach
  void configuredRules() {
    RulesFiles.remove(registry);
  }

  @Test
  void withoutFileTheConfiguredRulesApply() {
    AuctionRules avto = registry.forTenant("avto");

    assertEquals(RulesRegistry.BUILT_IN, registry.version());
    assertEquals(Duration.ofHours(1), avto.minDuration());
    assertEquals(Duration.ofDays(14), avto.maxDuration());
    assertEquals(Duration.ofDays(30), avto.maxStartDelay());
    assertTrue(avto.schedulingEnabled());
    assertEquals(4, avto.bidIncrements().size());
    assertEquals(registry.forTenant("tech"), avto);
  }

  @Test
  void fileOverridesForAllTenantsAndPerTenant() {
    assertTrue(RulesFiles.write(registry, VALID));

    AuctionRules avto = registry.forTenant("avto");
    AuctionRules tech = registry.forTenant("tech");
    assertTrue(registry.version().matches("[0-9a-f]{12}"));
    assertEquals(Duration.ofDays(7), avto.maxDuration());
    assertEquals(Duration.ofHours(1), avto.minDuration(), "not in the file: configured value");
    assertTrue(avto.schedulingEnabled());
    assertEquals(Duration.ofMinutes(30), tech.minDuration());
    assertEquals(Duration.ofDays(7), tech.maxDuration(), "defaults of the file apply under the tenant's own");
    assertFalse(tech.schedulingEnabled());
    assertEquals(new BigDecimal("2"), avto.stepFor(new BigDecimal("499.99")));
    assertEquals(new BigDecimal("20"), avto.stepFor(new BigDecimal("500")));
  }

  @Test
  void decimalsKeepTheirExactValue() {
    assertTrue(RulesFiles.write(registry, "defaults:\n  bidIncrements: [{from: 0, step: 0.5}, {from: 1000.00, step: 2.5}]"));

    AuctionRules rules = registry.forTenant("avto");
    assertEquals(new BigDecimal("0.5"), rules.stepFor(new BigDecimal("999.99")));
    assertEquals(new BigDecimal("2.5"), rules.stepFor(new BigDecimal("1000")));
    assertEquals("1000.00", rules.bidIncrements().get(1).from().toPlainString());
  }

  @Test
  void fileWithOnlyCommentsHasNoOverrides() {
    assertTrue(RulesFiles.write(registry, VALID));

    assertTrue(RulesFiles.write(registry, "# tenants:\n#   tech:\n#     maxDuration: 7d\n"));

    assertNotEquals(RulesRegistry.BUILT_IN, registry.version());
    assertEquals(Duration.ofDays(14), registry.forTenant("tech").maxDuration());
    assertTrue(registry.forTenant("tech").schedulingEnabled());
  }

  @Test
  void unchangedFileIsNotLoadedAgain() {
    assertTrue(RulesFiles.write(registry, VALID));
    String version = registry.version();

    assertFalse(RulesFiles.write(registry, VALID));
    assertEquals(version, registry.version());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "defaults: [not, a, map",
        "defaults:\n  maxDuraton: 7d",
        "tenants:\n  nobody:\n    maxDuration: 7d",
        "defaults:\n  maxDuration: forever",
        "defaults:\n  minDuration: 2d\n  maxDuration: 1d",
        "defaults:\n  bidIncrements: [{from: 0, step: 5}, {from: 100, step: 1}, {from: 50, step: 2}]",
        "defaults:\n  bidIncrements: [{from: 10, step: 5}]",
        "defaults:\n  bidIncrements: [{from: 0, step: 0.001}]",
        "logLevel: LOUD",
        "defaults:\n  bidIncrements: [{step: 1}]",
        "defaults:\n  bidIncrements: [~]",
        "defaults:\n  minDuration: \"\"",
        "defaults:\n  bidIncrements: [{from: 0, step: 1}, {from: 100.005, step: 5}]",
        "defaults:\n  maxDuration: 7d\n  maxDuration: 1d"
      })
  void refusedFileKeepsTheRulesInForce(String yaml) {
    assertTrue(RulesFiles.write(registry, VALID));
    String version = registry.version();

    assertFalse(RulesFiles.write(registry, yaml));

    assertEquals(version, registry.version());
    assertEquals(Duration.ofDays(7), registry.forTenant("avto").maxDuration());
  }

  @Test
  void logLevelChangesAndComesBackWithoutTheFile() {
    Logger app = Logger.getLogger(RulesRegistry.APP_LOGGER);
    Level configured = app.getLevel();

    RulesFiles.write(registry, "logLevel: WARN");
    assertEquals("WARN", app.getLevel().getName());

    RulesFiles.remove(registry);
    assertEquals(configured, app.getLevel());
  }
}
