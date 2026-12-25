package si.fri.rso.auctions.auction.api;

import io.smallrye.common.annotation.Blocking;
import io.smallrye.mutiny.Multi;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.sse.OutboundSseEvent;
import jakarta.ws.rs.sse.Sse;
import java.time.Duration;
import java.util.UUID;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import si.fri.rso.auctions.auction.api.specs.LiveAuctionApiSpec;
import si.fri.rso.auctions.auction.lib.dto.AuctionSummary;
import si.fri.rso.auctions.auction.live.LiveAuctions;
import si.fri.rso.auctions.auction.service.AuctionQueryService;
import si.fri.rso.auctions.auction.tenancy.TenantContext;

/** REST resource implementing {@link LiveAuctionApiSpec}. Public, like the auction itself. */
public class LiveAuctionResource implements LiveAuctionApiSpec {

  private final LiveAuctions liveAuctions;
  private final AuctionQueryService auctionQueryService;
  private final TenantContext tenantContext;
  private final Duration heartbeat;

  @Context Sse sse;

  public LiveAuctionResource(
      LiveAuctions liveAuctions,
      AuctionQueryService auctionQueryService,
      TenantContext tenantContext,
      @ConfigProperty(name = "rso.live.heartbeat") Duration heartbeat) {
    this.liveAuctions = liveAuctions;
    this.auctionQueryService = auctionQueryService;
    this.tenantContext = tenantContext;
    this.heartbeat = heartbeat;
  }

  /** Blocking only until the stream starts: an unknown auction is a normal 404, not an empty stream. */
  @Override
  @Blocking
  public Multi<OutboundSseEvent> watch(UUID id) {
    auctionQueryService.get(id);
    Multi<OutboundSseEvent> changes =
        liveAuctions.watch(tenantContext.getTenantId().orElseThrow(), id).map(this::toEvent);
    // A comment, which browsers ignore: proxies see that the stream is alive, and a client that is gone is noticed.
    Multi<OutboundSseEvent> heartbeats =
        Multi.createFrom()
            .ticks()
            .every(heartbeat)
            .onOverflow()
            .drop()
            .map(tick -> sse.newEventBuilder().comment("heartbeat").build());
    // One at a time: the default prefetch would queue up to 128 old states for a slow client.
    return Multi.createBy().merging().withRequests(1).streams(changes, heartbeats);
  }

  private OutboundSseEvent toEvent(AuctionSummary auction) {
    return sse.newEventBuilder()
        .name("auction")
        .mediaType(MediaType.APPLICATION_JSON_TYPE)
        .data(AuctionSummary.class, auction)
        .build();
  }
}
