package si.fri.rso.auctions.auction.api;

import java.util.List;
import si.fri.rso.auctions.auction.api.specs.AuctionApiSpec;
import si.fri.rso.auctions.auction.lib.dto.AuctionSummary;
import si.fri.rso.auctions.auction.service.AuctionQueryService;

/** REST resource implementing {@link AuctionApiSpec}. */
public class AuctionResource implements AuctionApiSpec {

  private final AuctionQueryService auctionQueryService;

  public AuctionResource(AuctionQueryService auctionQueryService) {
    this.auctionQueryService = auctionQueryService;
  }

  @Override
  public List<AuctionSummary> getAll() {
    return auctionQueryService.getAll();
  }
}
