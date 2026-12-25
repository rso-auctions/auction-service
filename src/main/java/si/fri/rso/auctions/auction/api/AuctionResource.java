package si.fri.rso.auctions.auction.api;

import jakarta.annotation.security.RolesAllowed;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.UriInfo;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.jboss.resteasy.reactive.RestResponse;
import si.fri.rso.auctions.auction.api.specs.AuctionApiSpec;
import si.fri.rso.auctions.auction.lib.dto.AuctionCreateRequest;
import si.fri.rso.auctions.auction.lib.dto.AuctionPage;
import si.fri.rso.auctions.auction.lib.dto.AuctionQuery;
import si.fri.rso.auctions.auction.lib.dto.AuctionSummary;
import si.fri.rso.auctions.auction.lib.dto.BidRequest;
import si.fri.rso.auctions.auction.lib.dto.BidResult;
import si.fri.rso.auctions.auction.lib.dto.BidView;
import si.fri.rso.auctions.auction.security.Roles;
import si.fri.rso.auctions.auction.service.AuctionCommandService;
import si.fri.rso.auctions.auction.service.AuctionQueryService;
import si.fri.rso.auctions.auction.service.BiddingService;

/**
 * REST resource implementing {@link AuctionApiSpec}. Reading is public; scheduling needs the role seller, bidding the
 * role bidder. The methods return plain values, so they run on a worker thread, which the blocking catalog-service client needs.
 */
public class AuctionResource implements AuctionApiSpec {

  private final AuctionQueryService auctionQueryService;
  private final AuctionCommandService auctionCommandService;
  private final BiddingService biddingService;

  @Context UriInfo uriInfo;

  public AuctionResource(
      AuctionQueryService auctionQueryService,
      AuctionCommandService auctionCommandService,
      BiddingService biddingService) {
    this.auctionQueryService = auctionQueryService;
    this.auctionCommandService = auctionCommandService;
    this.biddingService = biddingService;
  }

  @Override
  public AuctionPage find(AuctionQuery query) {
    return auctionQueryService.find(query);
  }

  @Override
  public AuctionSummary get(UUID id) {
    return auctionQueryService.get(id);
  }

  @Override
  @RolesAllowed(Roles.SELLER)
  public RestResponse<AuctionSummary> schedule(AuctionCreateRequest request) {
    AuctionSummary auction = auctionCommandService.schedule(request);
    URI location = uriInfo.getAbsolutePathBuilder().path(auction.id().toString()).build();
    return RestResponse.ResponseBuilder.<AuctionSummary>created(location).entity(auction).build();
  }

  @Override
  public List<BidView> getBids(UUID id) {
    return auctionQueryService.getBids(id);
  }

  @Override
  @RolesAllowed(Roles.BIDDER)
  public BidResult bid(UUID id, BidRequest request) {
    return biddingService.bid(id, request);
  }
}
