package si.fri.rso.auctions.auction.lib.dto;

import java.math.BigDecimal;
import java.time.Instant;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

/** An auction the signed-in user has bid on, and where they stand in it. */
public record MyBid(
    @Schema(required = true) AuctionSummary auction,
    @Schema(required = true, description = "The user's number in the public bid history", examples = "2") int bidder,
    @Schema(required = true, description = "The user's own maximum", examples = "2500.00") BigDecimal maxAmount,
    @Schema(required = true, description = "Whether the user leads (or, once it is over, had the highest bid)")
        boolean leading,
    @Schema(required = true, examples = "2026-12-24T17:58:12Z") Instant lastBidAt) {}
