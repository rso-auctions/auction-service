package si.fri.rso.auctions.auction.api.specs;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.BeanParam;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.List;
import java.util.UUID;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.headers.Header;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import org.jboss.resteasy.reactive.RestResponse;
import si.fri.rso.auctions.auction.api.specs.common.TenantApiResponses;
import si.fri.rso.auctions.auction.lib.dto.AuctionCreateRequest;
import si.fri.rso.auctions.auction.lib.dto.AuctionPage;
import si.fri.rso.auctions.auction.lib.dto.AuctionQuery;
import si.fri.rso.auctions.auction.lib.dto.AuctionSummary;
import si.fri.rso.auctions.auction.lib.dto.BidRequest;
import si.fri.rso.auctions.auction.lib.dto.BidResult;
import si.fri.rso.auctions.auction.lib.dto.BidView;
import si.fri.rso.auctions.auction.lib.dto.ErrorResponse;

/** API spec for auctions. */
@Tag(name = "Auctions", description = "Auctions of the tenant.")
@Path("/api/v1/auctions")
@Produces(MediaType.APPLICATION_JSON)
public interface AuctionApiSpec {

  /** Name of the bearer scheme set in application.properties. */
  String BEARER = "bearer";

  @Operation(
      summary = "List auctions",
      description =
          "Returns one page of the auctions: active first, then scheduled, each soonest end first; then ended and"
              + " cancelled, the latest end first.")
  @APIResponse(
      responseCode = "200",
      description = "One page; empty if the page is past the last one",
      content =
          @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = AuctionPage.class)))
  @APIResponse(
      responseCode = "400",
      description =
          "Page or size out of range (VALIDATION_FAILED), or missing or unknown tenant (TENANT_MISSING,"
              + " TENANT_UNKNOWN)",
      content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
  @APIResponse(
      responseCode = "404",
      description = "A query parameter that is no number, UUID or known status (NOT_FOUND)",
      content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
  @GET
  AuctionPage find(@Valid @BeanParam AuctionQuery query);

  @Operation(summary = "Get an auction")
  @TenantApiResponses
  @APIResponse(
      responseCode = "200",
      description = "The auction",
      content =
          @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = AuctionSummary.class)))
  @APIResponse(
      responseCode = "404",
      description = "No such auction in this tenant (AUCTION_NOT_FOUND)",
      content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
  @GET
  @Path("/{id}")
  AuctionSummary get(@PathParam("id") UUID id);

  @Operation(
      summary = "Put an item up for auction",
      description =
          "Schedules an auction of an approved item of the signed-in seller. catalog-service confirms the item over"
              + " gRPC first. Without startsAt (or with a start in the past) the auction starts at once. Role"
              + " seller.")
  @SecurityRequirement(name = BEARER)
  @APIResponse(
      responseCode = "201",
      description = "The new auction, SCHEDULED or ACTIVE",
      headers = @Header(name = "Location", description = "URL of the new auction"),
      content =
          @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = AuctionSummary.class)))
  @APIResponse(
      responseCode = "400",
      description =
          "Invalid or malformed body, or terms that do not fit together, e.g. too short (VALIDATION_FAILED,"
              + " MALFORMED_REQUEST), or missing or unknown tenant (TENANT_MISSING, TENANT_UNKNOWN)",
      content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
  @APIResponse(responseCode = "401", description = "No valid access token")
  @APIResponse(
      responseCode = "403",
      description =
          "Role seller missing, another tenant (TENANT_MISMATCH), or another seller's item (NOT_ITEM_OWNER)",
      content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
  @APIResponse(
      responseCode = "404",
      description = "No such item in the catalog of this tenant (ITEM_NOT_FOUND)",
      content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
  @APIResponse(
      responseCode = "409",
      description =
          "The item is not approved (ITEM_NOT_APPROVED) or already has a scheduled or running auction"
              + " (ITEM_ALREADY_IN_AUCTION), or the operator has paused scheduling for the tenant"
              + " (SCHEDULING_DISABLED, rules file)",
      content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
  @APIResponse(
      responseCode = "503",
      description =
          "catalog-service cannot confirm the item now (CATALOG_UNAVAILABLE)",
      headers = @Header(name = "Retry-After", description = "Seconds to wait"),
      content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
  @POST
  @Consumes(MediaType.APPLICATION_JSON)
  RestResponse<AuctionSummary> schedule(@NotNull @Valid AuctionCreateRequest request);

  @Operation(
      summary = "List the bids of an auction",
      description =
          "The public bid history, newest first (at most 100). Bidders appear as numbers, and hidden maximums that"
              + " are still in play are not shown.")
  @TenantApiResponses
  @APIResponse(
      responseCode = "200",
      description = "The latest bids",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_JSON,
              schema = @Schema(type = SchemaType.ARRAY, implementation = BidView.class)))
  @APIResponse(
      responseCode = "404",
      description = "No such auction in this tenant (AUCTION_NOT_FOUND)",
      content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
  @GET
  @Path("/{id}/bids")
  List<BidView> getBids(@PathParam("id") UUID id);

  @Operation(
      summary = "Bid on an auction",
      description =
          "Places a proxy bid: the signed-in user names the most they would pay, and the price rises only as far as"
              + " needed to beat the others by one increment. The leader can raise their own maximum without raising"
              + " the price (unless it reaches the reserve). A bid in the last minutes extends the auction (soft close). The answer says whether the"
              + " bidder leads now. Role bidder.")
  @SecurityRequirement(name = BEARER)
  @APIResponse(
      responseCode = "200",
      description = "The bid was accepted",
      content =
          @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = BidResult.class)))
  @APIResponse(
      responseCode = "400",
      description =
          "Invalid or malformed body (VALIDATION_FAILED, MALFORMED_REQUEST), or missing or unknown tenant"
              + " (TENANT_MISSING, TENANT_UNKNOWN)",
      content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
  @APIResponse(responseCode = "401", description = "No valid access token")
  @APIResponse(
      responseCode = "403",
      description = "Role bidder missing, another tenant (TENANT_MISMATCH), or the user's own auction (OWN_AUCTION)",
      content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
  @APIResponse(
      responseCode = "404",
      description = "No such auction in this tenant (AUCTION_NOT_FOUND)",
      content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
  @APIResponse(
      responseCode = "409",
      description =
          "The auction has not started or is over (AUCTION_NOT_ACTIVE), the bid is below the lowest one accepted now"
              + " or not above the leader's own maximum (BID_TOO_LOW), or other bids kept getting in first"
              + " (BID_CONFLICT, try again)",
      content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
  @POST
  @Path("/{id}/bids")
  @Consumes(MediaType.APPLICATION_JSON)
  BidResult bid(@PathParam("id") UUID id, @NotNull @Valid BidRequest request);
}
