package si.fri.rso.auctions.auction.mappers;

import java.util.List;
import org.mapstruct.Mapper;
import si.fri.rso.auctions.auction.lib.dto.AuctionSummary;
import si.fri.rso.auctions.auction.mappers.common.CommonMapperConfig;
import si.fri.rso.auctions.auction.persistence.models.AuctionSummaryEntity;

/** Maps auction summaries between the persistence and API representations. */
@Mapper(config = CommonMapperConfig.class)
public interface AuctionSummaryMapper {

  AuctionSummary toDto(AuctionSummaryEntity entity);

  List<AuctionSummary> toDtos(List<AuctionSummaryEntity> entities);
}
