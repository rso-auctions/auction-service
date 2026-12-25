package si.fri.rso.auctions.auction.lib.dto;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

/** Result of rebuilding the read models from the event log. */
public record ProjectionRebuild(
    @Schema(required = true, description = "Events replayed", examples = "1250") long events,
    @Schema(required = true, description = "Auctions in the rebuilt read model", examples = "87") long auctions,
    @Schema(required = true, description = "How long it took, in milliseconds", examples = "420") long durationMs) {}
