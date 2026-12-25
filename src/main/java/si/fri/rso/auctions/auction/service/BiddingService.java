package si.fri.rso.auctions.auction.service;

import java.util.UUID;
import si.fri.rso.auctions.auction.lib.dto.BidRequest;
import si.fri.rso.auctions.auction.lib.dto.BidResult;

/** Bids on auctions (CQRS write side). */
public interface BiddingService {

  /**
   * Places a bid of the signed-in user, who names the most they would pay (proxy bidding).
   *
   * @throws si.fri.rso.auctions.auction.exceptions.AuctionNotFoundException if there is no such auction
   * @throws si.fri.rso.auctions.auction.exceptions.BidConflictException if other bids kept getting in first
   */
  BidResult bid(UUID auctionId, BidRequest request);
}
