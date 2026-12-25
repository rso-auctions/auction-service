package si.fri.rso.auctions.auction.lib.dto;

import java.util.List;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

/** One page of auctions; the same shape as catalog-service's CatalogItemPage. */
public record AuctionPage(
    @Schema(required = true) List<AuctionSummary> items,
    @Schema(required = true, description = "Zero-based number of this page", examples = "0") int page,
    @Schema(required = true, examples = "20") int size,
    @Schema(required = true, description = "Auctions matching the query on all pages", examples = "57")
        long totalCount,
    @Schema(required = true, examples = "3") int totalPages,
    @Schema(required = true) boolean hasNext) {}
