package si.fri.rso.auctions.auction.api;

import jakarta.annotation.security.RolesAllowed;
import java.util.List;
import java.util.UUID;
import si.fri.rso.auctions.auction.api.specs.MyBidsApiSpec;
import si.fri.rso.auctions.auction.lib.dto.MyBid;
import si.fri.rso.auctions.auction.security.CurrentUser;
import si.fri.rso.auctions.auction.security.Roles;
import si.fri.rso.auctions.auction.service.AuctionQueryService;

/** REST resource implementing {@link MyBidsApiSpec}. Needs the role bidder; shows only the caller's own bids. */
public class MyBidsResource implements MyBidsApiSpec {

  private final AuctionQueryService auctionQueryService;
  private final CurrentUser currentUser;

  public MyBidsResource(AuctionQueryService auctionQueryService, CurrentUser currentUser) {
    this.auctionQueryService = auctionQueryService;
    this.currentUser = currentUser;
  }

  @Override
  @RolesAllowed(Roles.BIDDER)
  public List<MyBid> getMine(UUID auctionId) {
    return auctionQueryService.getBidsOf(currentUser.requireId(), auctionId);
  }
}
