package si.fri.rso.auctions.auction.lib.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.QueryParam;
import java.util.UUID;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;

/** Which auctions to list, and which page of them. */
public record AuctionQuery(
    @Parameter(description = "Only auctions in this status") @QueryParam("status") AuctionStatus status,
    @Parameter(description = "Only auctions of this item, e.g. to find its running one") @QueryParam("itemId")
        UUID itemId,
    @Parameter(description = "Zero-based page number") @QueryParam("page") @DefaultValue("0") @Min(0) @Max(10_000)
        int page,
    @Parameter(description = "Auctions per page, at most 100") @QueryParam("size") @DefaultValue("20") @Min(1)
        @Max(100)
        int size) {}
