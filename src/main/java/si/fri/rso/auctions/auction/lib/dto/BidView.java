package si.fri.rso.auctions.auction.lib.dto;

import java.math.BigDecimal;
import java.time.Instant;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

/** One bid in an auction's public history. */
public record BidView(
    @Schema(required = true, description = "Number of the bidder within this auction, by first bid", examples = "2")
        int bidder,
    @Schema(
            required = true,
            description = "The amount bid; for a bidder who took the lead the price, not their hidden maximum",
            examples = "1850.00")
        BigDecimal amount,
    @Schema(required = true, description = "Price after the bid", examples = "1860.00") BigDecimal price,
    @Schema(required = true, description = "Whether this bidder led after the bid") boolean leading,
    @Schema(required = true, examples = "2026-12-24T17:58:12Z") Instant placedAt) {}
