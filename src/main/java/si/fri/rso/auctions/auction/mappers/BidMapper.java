package si.fri.rso.auctions.auction.mappers;

import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import si.fri.rso.auctions.auction.domain.ReserveState;
import si.fri.rso.auctions.auction.lib.dto.BidView;
import si.fri.rso.auctions.auction.lib.dto.ReserveStatus;
import si.fri.rso.auctions.auction.mappers.common.CommonMapperConfig;
import si.fri.rso.auctions.auction.persistence.models.AuctionBidEntity;

/** Maps bids to their API representations. */
@Mapper(config = CommonMapperConfig.class)
public interface BidMapper {

  @Mapping(target = "bidder", source = "bidderNumber")
  BidView toView(AuctionBidEntity entity);

  List<BidView> toViews(List<AuctionBidEntity> entities);

  ReserveStatus toStatus(ReserveState state);
}
