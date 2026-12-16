package si.fri.rso.auctions.auction.rules;

import java.math.BigDecimal;

/** From a current price of {@code from} on, a new bid must be at least {@code step} higher. */
public record BidIncrement(BigDecimal from, BigDecimal step) {}
