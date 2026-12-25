package si.fri.rso.auctions.auction.lib.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

/** One auction in a list, as exposed through the API. */
public record AuctionSummary(
    @Schema(required = true, examples = "0b6f3c1e-6a8e-4a51-9a52-2f3d9a8f1c11") UUID id,
    @Schema(required = true, description = "Item in catalog-service", examples = "5d1c2e7a-3f4b-4c6d-8e9f-0a1b2c3d4e5f")
        UUID itemId,
    @Schema(required = true, examples = "Volkswagen Golf 1.6 TDI, 2014") String title,
    @Schema(required = true) AuctionStatus status,
    @Schema(description = "How it ended; empty unless ENDED") AuctionOutcome outcome,
    @Schema(required = true, description = "Price the leader pays now, or the starting price without bids", examples = "4500.00")
        BigDecimal currentPrice,
    @Schema(
            description = "Lowest bid accepted now, by the tenant's increment table; empty once the auction is over",
            examples = "4510.00")
        BigDecimal minimumNextBid,
    @Schema(required = true, description = "ISO 4217 code", pattern = "^[A-Z]{3}$", examples = "EUR")
        String currency,
    @Schema(required = true, description = "Number of bids", examples = "7") int bidCount,
    @Schema(required = true, description = "Whether there is a hidden reserve price and the highest bid reaches it")
        ReserveStatus reserve,
    @Schema(required = true, examples = "2026-12-20T18:00:00Z") Instant startsAt,
    @Schema(required = true, description = "Planned end; soft close may extend it", examples = "2026-12-24T18:00:00Z")
        Instant endsAt) {}
