package si.fri.rso.auctions.auction.service;

import java.util.List;
import java.util.UUID;
import si.fri.rso.auctions.auction.lib.dto.AuctionSummary;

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
}
