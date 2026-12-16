package si.fri.rso.auctions.auction.api.specs;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import si.fri.rso.auctions.auction.api.specs.common.TenantApiResponses;
import si.fri.rso.auctions.auction.lib.dto.AuctionRulesView;

/** API spec for the tenant's auction rules. */
@Tag(name = "Rules", description = "Auction rules of the tenant, changeable while the service runs.")
@Path("/api/v1/rules")
@Produces(MediaType.APPLICATION_JSON)
public interface RulesApiSpec {

  @Operation(
      summary = "Get the auction rules",
      description =
          "Returns the rules the tenant's auctions follow right now: durations, whether scheduling is on, the bid"
              + " increment table. They come from the configuration and the rules file and can change without a"
              + " restart. Public.")
  @TenantApiResponses
  @APIResponse(
      responseCode = "200",
      description = "The rules in force",
      content =
          @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = AuctionRulesView.class)))
  @GET
  AuctionRulesView get();
}
