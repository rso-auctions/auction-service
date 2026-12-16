package si.fri.rso.auctions.auction.lib.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

/** A seller's request to put an approved item up for auction. Prices are in the platform's currency. */
public record AuctionCreateRequest(
    @Schema(required = true, description = "Approved item of the signed-in seller in catalog-service")
        @NotNull
        UUID itemId,
    @Schema(required = true, description = "Price the bidding starts at", examples = "1500.00")
        @NotNull
        @DecimalMin("1.00")
        @Digits(integer = 10, fraction = 2)
        BigDecimal startingPrice,
    @Schema(description = "Hidden minimum for a sale; not shown to bidders. Empty: no reserve", examples = "2000.00")
        @DecimalMin("1.00")
        @Digits(integer = 10, fraction = 2)
        BigDecimal reservePrice,
    @Schema(description = "Start; empty or in the past: now", examples = "2026-12-20T18:00:00Z") Instant startsAt,
    @Schema(required = true, description = "Planned end; 1 h to 14 days after the start", examples = "2026-12-27T18:00:00Z")
        @NotNull
        Instant endsAt) {}
