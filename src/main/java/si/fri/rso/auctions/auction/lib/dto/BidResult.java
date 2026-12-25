package si.fri.rso.auctions.auction.lib.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

/** What an accepted bid led to, for the bidder who placed it. */
public record BidResult(
    @Schema(required = true, examples = "0b6f3c1e-6a8e-4a51-9a52-2f3d9a8f1c11") UUID auctionId,
    @Schema(required = true, description = "Whether the bidder leads now; false: someone's hidden maximum is higher")
        boolean leading,
    @Schema(required = true, description = "The bidder's own maximum", examples = "2500.00") BigDecimal maxAmount,
    @Schema(required = true, description = "Price after the bid", examples = "1860.00") BigDecimal currentPrice,
    @Schema(required = true, description = "Lowest bid accepted from others now", examples = "1870.00")
        BigDecimal minimumNextBid,
    @Schema(required = true, examples = "7") int bidCount,
    @Schema(required = true) ReserveStatus reserve,
    @Schema(required = true, description = "End of the auction; a late bid extends it", examples = "2026-12-27T18:01:30Z")
        Instant endsAt) {}
