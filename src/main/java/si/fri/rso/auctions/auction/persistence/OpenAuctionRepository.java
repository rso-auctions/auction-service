package si.fri.rso.auctions.auction.persistence;

import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.UUID;
import si.fri.rso.auctions.auction.persistence.models.OpenAuctionEntity;

/** Repository for {@link OpenAuctionEntity}. */
@ApplicationScoped
public class OpenAuctionRepository implements PanacheRepositoryBase<OpenAuctionEntity, UUID> {}
