package si.fri.rso.auctions.auction.lib.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

/** A bid: the most the bidder is willing to pay, in the auction's currency. */
public record BidRequest(
    @Schema(
            required = true,
            description =
                "Highest amount the bidder would pay. Stays hidden; the price rises only as far as needed to lead",
            examples = "2500.00")
        @NotNull
        @DecimalMin("1.00")
        @Digits(integer = 10, fraction = 2)
        BigDecimal maxAmount) {}
