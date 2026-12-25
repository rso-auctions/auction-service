package si.fri.rso.auctions.auction.service;

import java.util.List;
import java.util.UUID;
import si.fri.rso.auctions.auction.lib.dto.AuctionSummary;
import si.fri.rso.auctions.auction.lib.dto.BidView;
import si.fri.rso.auctions.auction.lib.dto.MyBid;

/** Read operations on auctions (CQRS query side). */
public interface AuctionQueryService {

  /** Returns all auctions of the current tenant: active first, then scheduled, ended, cancelled; soonest end first. */
  List<AuctionSummary> getAll();

  /**
   * One auction of the current tenant.
   *
   * @throws si.fri.rso.auctions.auction.exceptions.AuctionNotFoundException if there is none with this id
   */
  AuctionSummary get(UUID id);

  /**
   * The latest bids of an auction, newest first, without anything that identifies the bidders.
   *
   * @throws si.fri.rso.auctions.auction.exceptions.AuctionNotFoundException if there is none with this id
   */
  List<BidView> getBids(UUID auctionId);

  /**
   * The auctions a user has bid on, with their hidden maximum: only for that user.
   *
   * @param auctionId only this auction, or {@code null} for all
   */
  List<MyBid> getBidsOf(String bidderId, UUID auctionId);
}
