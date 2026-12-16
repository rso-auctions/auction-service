package si.fri.rso.auctions.auction.service;

import si.fri.rso.auctions.auction.lib.dto.AuctionCreateRequest;
import si.fri.rso.auctions.auction.lib.dto.AuctionSummary;

/** Commands on auctions (CQRS write side). */
public interface AuctionCommandService {

  /**
   * Puts an approved item of the signed-in seller up for auction, after checking it with catalog-service.
   *
   * @return the new auction, SCHEDULED or (starting now) ACTIVE
   */
  AuctionSummary schedule(AuctionCreateRequest request);
}
