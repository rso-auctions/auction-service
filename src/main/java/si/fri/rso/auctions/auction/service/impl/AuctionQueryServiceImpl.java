package si.fri.rso.auctions.auction.service.impl;

import io.quarkus.hibernate.orm.panache.PanacheQuery;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import si.fri.rso.auctions.auction.exceptions.AuctionNotFoundException;
import si.fri.rso.auctions.auction.lib.dto.AuctionPage;
import si.fri.rso.auctions.auction.lib.dto.AuctionQuery;
import si.fri.rso.auctions.auction.lib.dto.AuctionSummary;
import si.fri.rso.auctions.auction.lib.dto.BidView;
import si.fri.rso.auctions.auction.lib.dto.MyBid;
import si.fri.rso.auctions.auction.mappers.AuctionSummaryMapper;
import si.fri.rso.auctions.auction.mappers.BidMapper;
import si.fri.rso.auctions.auction.persistence.AuctionBidRepository;
import si.fri.rso.auctions.auction.persistence.AuctionBidderRepository;
import si.fri.rso.auctions.auction.persistence.AuctionSummaryRepository;
import si.fri.rso.auctions.auction.persistence.models.AuctionBidderEntity;
import si.fri.rso.auctions.auction.persistence.models.AuctionSummaryEntity;
import si.fri.rso.auctions.auction.persistence.models.AuctionSummaryStatus;
import si.fri.rso.auctions.auction.rules.AuctionRules;
import si.fri.rso.auctions.auction.rules.RulesRegistry;
import si.fri.rso.auctions.auction.service.AuctionQueryService;
import si.fri.rso.auctions.auction.tenancy.TenantContext;

/**
 * Default implementation of {@link AuctionQueryService}: reads only the read models, never the event log.
 * Transactional, so it does not rely on a REST request for its session. Callers outside an HTTP request must set the
 * tenant with {@code TenantScope}.
 */
@ApplicationScoped
@Transactional
public class AuctionQueryServiceImpl implements AuctionQueryService {

  /** The history and "my bids" show the latest ones; nobody reads further back on the page. */
  private static final int MAX_BIDS = 100;

  private final AuctionSummaryRepository auctionSummaryRepository;
  private final AuctionBidRepository auctionBidRepository;
  private final AuctionBidderRepository auctionBidderRepository;
  private final AuctionSummaryMapper auctionSummaryMapper;
  private final BidMapper bidMapper;
  private final RulesRegistry rulesRegistry;
  private final TenantContext tenantContext;

  public AuctionQueryServiceImpl(
      AuctionSummaryRepository auctionSummaryRepository,
      AuctionBidRepository auctionBidRepository,
      AuctionBidderRepository auctionBidderRepository,
      AuctionSummaryMapper auctionSummaryMapper,
      BidMapper bidMapper,
      RulesRegistry rulesRegistry,
      TenantContext tenantContext) {
    this.auctionSummaryRepository = auctionSummaryRepository;
    this.auctionBidRepository = auctionBidRepository;
    this.auctionBidderRepository = auctionBidderRepository;
    this.auctionSummaryMapper = auctionSummaryMapper;
    this.bidMapper = bidMapper;
    this.rulesRegistry = rulesRegistry;
    this.tenantContext = tenantContext;
  }

  @Override
  public AuctionPage find(AuctionQuery query) {
    AuctionSummaryStatus status =
        query.status() == null ? null : AuctionSummaryStatus.valueOf(query.status().name());
    PanacheQuery<AuctionSummaryEntity> found =
        auctionSummaryRepository.findForDisplay(status, query.itemId()).page(query.page(), query.size());
    long totalCount = found.count();
    int totalPages = Math.toIntExact((totalCount + query.size() - 1) / query.size());
    return new AuctionPage(
        auctionSummaryMapper.toDtos(found.list(), rules()),
        query.page(),
        query.size(),
        totalCount,
        totalPages,
        query.page() + 1 < totalPages);
  }

  @Override
  public AuctionSummary get(UUID id) {
    return getVersioned(id).auction();
  }

  @Override
  public Versioned getVersioned(UUID id) {
    return auctionSummaryRepository
        .findByIdOptional(id)
        .map(
            summary ->
                new Versioned(summary.getLastEventVersion(), auctionSummaryMapper.toDto(summary, rules())))
        .orElseThrow(AuctionNotFoundException::new);
  }

  @Override
  public List<BidView> getBids(UUID auctionId) {
    if (auctionSummaryRepository.findById(auctionId) == null) {
      throw new AuctionNotFoundException();
    }
    return bidMapper.toViews(auctionBidRepository.latest(auctionId, MAX_BIDS));
  }

  @Override
  public List<MyBid> getBidsOf(String bidderId, UUID auctionId) {
    List<AuctionBidderEntity> mine =
        auctionId == null
            ? auctionBidderRepository.latestOf(bidderId, MAX_BIDS)
            : Stream.ofNullable(
                    auctionBidderRepository.findById(new AuctionBidderEntity.Key(auctionId, bidderId)))
                .toList();
    if (mine.isEmpty()) {
      return List.of();
    }
    List<UUID> auctionIds = mine.stream().map(bidder -> bidder.getKey().auctionId()).toList();
    Map<UUID, AuctionSummaryEntity> auctions =
        auctionSummaryRepository.list("id in ?1", auctionIds).stream()
            .collect(Collectors.toMap(AuctionSummaryEntity::getId, Function.identity()));
    AuctionRules rules = rules();
    return mine.stream()
        .map(
            bidder -> {
              AuctionSummaryEntity auction = auctions.get(bidder.getKey().auctionId());
              return new MyBid(
                  auctionSummaryMapper.toDto(auction, rules),
                  bidder.getBidderNumber(),
                  bidder.getMaxAmount(),
                  bidderId.equals(auction.getLeaderId()),
                  bidder.getLastBidAt());
            })
        .toList();
  }

  private AuctionRules rules() {
    return rulesRegistry.forTenant(tenantContext.getTenantId().orElseThrow());
  }
}
