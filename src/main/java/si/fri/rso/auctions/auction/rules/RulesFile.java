package si.fri.rso.auctions.auction.rules;

import java.util.List;
import java.util.Map;

/**
 * The rules file (YAML) as written by the operator, usually a mounted ConfigMap. Every field is optional; what is
 * missing keeps the value from application.properties. Unknown fields are refused, so a typo does not go unnoticed.
 *
 * <pre>
 * logLevel: DEBUG              # level of si.fri.rso (ERROR, WARN, INFO, DEBUG)
 * defaults:                    # for every tenant
 *   maxDuration: 14d
 *   softClose: 2m              # a bid in the last 2 minutes moves the end to 2 minutes after it; 0s: off
 *   bidIncrements: [{from: 0, step: 1}, {from: 100, step: 5}]
 * tenants:
 *   tech:                      # only for this tenant, on top of defaults
 *     maxDuration: 7d
 *     scheduling: false        # feature flag: sellers may not schedule auctions for now
 * </pre>
 */
public record RulesFile(String logLevel, Override defaults, Map<String, Override> tenants) {

  /** Values that replace the ones beneath them; null keeps them. Durations as in Quarkus config: 90m, 1h, 14d. */
  public record Override(
      String minDuration,
      String maxDuration,
      String maxStartDelay,
      String softClose,
      Boolean scheduling,
      List<BidIncrement> bidIncrements) {

    AuctionRules applyTo(AuctionRules base) {
      return new AuctionRules(
          minDuration == null ? base.minDuration() : Durations.parse("minDuration", minDuration),
          maxDuration == null ? base.maxDuration() : Durations.parse("maxDuration", maxDuration),
          maxStartDelay == null ? base.maxStartDelay() : Durations.parse("maxStartDelay", maxStartDelay),
          softClose == null ? base.softClose() : Durations.parse("softClose", softClose),
          scheduling == null ? base.schedulingEnabled() : scheduling,
          bidIncrements == null ? base.bidIncrements() : bidIncrements);
    }
  }
}
