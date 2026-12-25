package si.fri.rso.auctions.auction.mappers;

import java.math.BigDecimal;
import java.util.List;
import org.mapstruct.Context;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;
import si.fri.rso.auctions.auction.lib.dto.AuctionSummary;
import si.fri.rso.auctions.auction.mappers.common.CommonMapperConfig;
import si.fri.rso.auctions.auction.persistence.models.AuctionSummaryEntity;
import si.fri.rso.auctions.auction.rules.AuctionRules;

/**
 * Maps auction summaries between the persistence and API representations. The lowest next bid is not stored: it
 * follows from the price and the tenant's rules as they are now, which may change without an event.
 */
@Mapper(config = CommonMapperConfig.class)
public interface AuctionSummaryMapper {

  @Mapping(target = "minimumNextBid", source = "entity", qualifiedByName = "minimumNextBid")
  AuctionSummary toDto(AuctionSummaryEntity entity, @Context AuctionRules rules);

  List<AuctionSummary> toDtos(List<AuctionSummaryEntity> entities, @Context AuctionRules rules);

  @Named("minimumNextBid")
  default BigDecimal minimumNextBid(AuctionSummaryEntity entity, @Context AuctionRules rules) {
    return switch (entity.getStatus()) {
      case SCHEDULED, ACTIVE -> rules.minimumBid(entity.getCurrentPrice(), entity.getBidCount());
      case ENDED, CANCELLED -> null;
    };
  }
}
