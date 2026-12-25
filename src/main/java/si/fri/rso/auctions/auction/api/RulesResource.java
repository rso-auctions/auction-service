package si.fri.rso.auctions.auction.api;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import si.fri.rso.auctions.auction.api.specs.RulesApiSpec;
import si.fri.rso.auctions.auction.lib.dto.AuctionRulesView;
import si.fri.rso.auctions.auction.rules.AuctionRules;
import si.fri.rso.auctions.auction.rules.RulesRegistry;
import si.fri.rso.auctions.auction.tenancy.TenantContext;

/** REST resource implementing {@link RulesApiSpec}. Public. */
public class RulesResource implements RulesApiSpec {

  private final RulesRegistry rulesRegistry;
  private final TenantContext tenantContext;
  private final String currency;

  public RulesResource(
      RulesRegistry rulesRegistry,
      TenantContext tenantContext,
      @ConfigProperty(name = "rso.auctions.currency") String currency) {
    this.rulesRegistry = rulesRegistry;
    this.tenantContext = tenantContext;
    this.currency = currency;
  }

  @Override
  public AuctionRulesView get() {
    RulesRegistry.Versioned current = rulesRegistry.forTenantWithVersion(tenantContext.getTenantId().orElseThrow());
    AuctionRules rules = current.rules();
    return new AuctionRulesView(
        currency,
        rules.minDuration(),
        rules.maxDuration(),
        rules.maxStartDelay(),
        rules.softClose(),
        rules.schedulingEnabled(),
        rules.bidIncrements().stream()
            .map(i -> new AuctionRulesView.Increment(i.from(), i.step()))
            .toList(),
        current.version());
  }
}
