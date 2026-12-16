package si.fri.rso.auctions.auction.service.impl;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;
import java.util.List;
import java.util.UUID;
import si.fri.rso.auctions.auction.exceptions.AuctionNotFoundException;
import si.fri.rso.auctions.auction.lib.dto.AuctionSummary;
import si.fri.rso.auctions.auction.mappers.AuctionSummaryMapper;
import si.fri.rso.auctions.auction.persistence.AuctionSummaryRepository;
import si.fri.rso.auctions.auction.service.AuctionQueryService;

/**
 * Default implementation of {@link AuctionQueryService}. Transactional, so it does not rely on a REST request for its
 * session. Callers outside an HTTP request must set the tenant with {@code TenantScope}.
 */
@ApplicationScoped
@Transactional
public class AuctionQueryServiceImpl implements AuctionQueryService {

  private final AuctionSummaryRepository auctionSummaryRepository;
  private final AuctionSummaryMapper auctionSummaryMapper;

  public AuctionQueryServiceImpl(
      AuctionSummaryRepository auctionSummaryRepository, AuctionSummaryMapper auctionSummaryMapper) {
    this.auctionSummaryRepository = auctionSummaryRepository;
    this.auctionSummaryMapper = auctionSummaryMapper;
  }

  @Override
  public List<AuctionSummary> getAll() {
    return auctionSummaryMapper.toDtos(auctionSummaryRepository.listAllForDisplay());
  }

  @Override
  public AuctionSummary get(UUID id) {
    return auctionSummaryRepository
        .findByIdOptional(id)
        .map(auctionSummaryMapper::toDto)
        .orElseThrow(AuctionNotFoundException::new);
  }
}
