package si.fri.rso.auctions.auction.api.specs;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import si.fri.rso.auctions.auction.api.specs.common.TenantApiResponses;
import si.fri.rso.auctions.auction.lib.dto.AuctionSummary;

/** API spec for auctions. */
@Tag(name = "Auctions", description = "Auctions of the tenant.")
@Path("/api/v1/auctions")
@Produces(MediaType.APPLICATION_JSON)
public interface AuctionApiSpec {

  @Operation(
      summary = "List auctions",
      description =
          "Returns all auctions: active first, then scheduled, ended and cancelled; within each status the one"
              + " ending soonest first.")
  @TenantApiResponses
  @APIResponse(
      responseCode = "200",
      description = "All auctions",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_JSON,
              schema = @Schema(type = SchemaType.ARRAY, implementation = AuctionSummary.class)))
  @GET
  List<AuctionSummary> getAll();
}
