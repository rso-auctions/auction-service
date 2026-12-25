package si.fri.rso.auctions.auction.api.specs;

import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import si.fri.rso.auctions.auction.lib.dto.ErrorResponse;
import si.fri.rso.auctions.auction.lib.dto.ProjectionRebuild;

/** API spec for maintaining the read models. */
@Tag(name = "Administration", description = "For the tenant's administrator.")
@Path("/api/v1/admin/projections")
@Produces(MediaType.APPLICATION_JSON)
public interface ProjectionApiSpec {

  @Operation(
      summary = "Rebuild the read models",
      description =
          "Deletes the tenant's read models (auction list, bid history, my bids) and builds them again by replaying"
              + " its event log. Readers see the old data until the new is complete; bids wait meanwhile. Role"
              + " tenant-admin.")
  @SecurityRequirement(name = AuctionApiSpec.BEARER)
  @APIResponse(
      responseCode = "200",
      description = "Rebuilt",
      content = @Content(schema = @Schema(implementation = ProjectionRebuild.class)))
  @APIResponse(
      responseCode = "400",
      description = "Missing or unknown tenant (TENANT_MISSING, TENANT_UNKNOWN)",
      content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
  @APIResponse(responseCode = "401", description = "No valid access token")
  @APIResponse(
      responseCode = "403",
      description = "Role tenant-admin missing, or another tenant (TENANT_MISMATCH)",
      content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
  @POST
  @Path("/rebuild")
  ProjectionRebuild rebuild();
}
