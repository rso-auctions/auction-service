package si.fri.rso.auctions.auction.api.specs;

import io.smallrye.mutiny.Multi;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.sse.OutboundSseEvent;
import java.util.UUID;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import si.fri.rso.auctions.auction.api.specs.common.TenantApiResponses;
import si.fri.rso.auctions.auction.lib.dto.AuctionSummary;
import si.fri.rso.auctions.auction.lib.dto.ErrorResponse;

/**
 * API spec for live prices. Under a path of its own, /api/v1/live, because the gateway must not cut these answers
 * off after its usual timeout.
 */
@Tag(name = "Live", description = "Changes of auctions as they happen.")
@Path("/api/v1/live")
public interface LiveAuctionApiSpec {

  @Operation(
      summary = "Watch an auction",
      description =
          "Server-Sent Events: an event \"auction\" with the auction as in GET /auctions/{id}, at once and then after"
              + " every visible change (price, number of bids, end, status). The stream stays open; comments in"
              + " between keep it alive. Public.")
  @TenantApiResponses
  @APIResponse(
      responseCode = "200",
      description = "The stream; the data of each event is the auction as JSON",
      content =
          @Content(
              mediaType = MediaType.SERVER_SENT_EVENTS,
              schema = @Schema(implementation = AuctionSummary.class)))
  @APIResponse(
      responseCode = "404",
      description = "No such auction in this tenant (AUCTION_NOT_FOUND)",
      content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
  @GET
  @Path("/auctions/{id}")
  @Produces(MediaType.SERVER_SENT_EVENTS)
  Multi<OutboundSseEvent> watch(@PathParam("id") UUID id);
}
