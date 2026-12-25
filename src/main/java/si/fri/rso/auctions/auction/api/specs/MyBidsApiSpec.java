package si.fri.rso.auctions.auction.api.specs;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import java.util.List;
import java.util.UUID;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import si.fri.rso.auctions.auction.lib.dto.ErrorResponse;
import si.fri.rso.auctions.auction.lib.dto.MyBid;

/** API spec for the signed-in user's own bids. */
@Tag(name = "Bids", description = "Bidding on the tenant's auctions.")
@Path("/api/v1/my-bids")
@Produces(MediaType.APPLICATION_JSON)
public interface MyBidsApiSpec {

  @Operation(
      summary = "List the auctions I have bid on",
      description =
          "The signed-in user's auctions with their own hidden maximum and whether they lead, the latest bid first"
              + " (at most 100). With auctionId only that auction, or an empty list. Role bidder.")
  @SecurityRequirement(name = AuctionApiSpec.BEARER)
  @APIResponse(
      responseCode = "200",
      description = "Auctions with the user's bids",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_JSON,
              schema = @Schema(type = SchemaType.ARRAY, implementation = MyBid.class)))
  @APIResponse(
      responseCode = "400",
      description = "Missing or unknown tenant (TENANT_MISSING, TENANT_UNKNOWN)",
      content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
  @APIResponse(responseCode = "401", description = "No valid access token")
  @APIResponse(
      responseCode = "403",
      description = "Role bidder missing, or another tenant (TENANT_MISMATCH)",
      content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
  @GET
  List<MyBid> getMine(@Parameter(description = "Only this auction") @QueryParam("auctionId") UUID auctionId);
}
