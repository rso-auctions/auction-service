package si.fri.rso.auctions.auction.lib.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

/**
 * The rules a tenant's auctions follow right now, for forms that want to show the limits before sending. Durations as
 * ISO-8601 text (PT1H), not seconds.
 */
public record AuctionRulesView(
    @Schema(examples = "EUR") String currency,
    @Schema(description = "Shortest auction (ISO-8601)", examples = "PT1H") @JsonFormat(shape = JsonFormat.Shape.STRING)
        Duration minDuration,
    @Schema(description = "Longest auction (ISO-8601)", examples = "PT336H") @JsonFormat(shape = JsonFormat.Shape.STRING)
        Duration maxDuration,
    @Schema(description = "How far ahead an auction may start (ISO-8601)", examples = "PT720H") @JsonFormat(shape = JsonFormat.Shape.STRING)
        Duration maxStartDelay,
    @Schema(description = "A bid this close to the end extends the auction to this long after the bid (ISO-8601)", examples = "PT2M")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        Duration softClose,
    @Schema(description = "Whether sellers may schedule auctions now") boolean schedulingEnabled,
    @Schema(description = "From a current price of from on, a bid must be at least step higher")
        List<Increment> bidIncrements,
    @Schema(description = "Version of the rules: the start of the rules file's SHA-256, or built-in",
        examples = "3f2a9c41d0be") String version) {

  public record Increment(BigDecimal from, BigDecimal step) {}
}
