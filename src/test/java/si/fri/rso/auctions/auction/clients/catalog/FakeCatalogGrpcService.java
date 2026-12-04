package si.fri.rso.auctions.auction.clients.catalog;

import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.quarkus.grpc.GrpcService;
import io.quarkus.grpc.RegisterInterceptor;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import si.fri.rso.auctions.contracts.catalog.v1.CatalogService;
import si.fri.rso.auctions.contracts.catalog.v1.GetItemForAuctionRequest;
import si.fri.rso.auctions.contracts.catalog.v1.GetItemForAuctionResponse;

/**
 * Stand-in for catalog-service in tests, served by this application's own gRPC server (tests only). The answers come
 * from {@link FakeCatalog}.
 */
@GrpcService
@RegisterInterceptor(FakeCatalogGrpcService.TenantRecorder.class)
public class FakeCatalogGrpcService implements CatalogService {

  private final FakeCatalog fake;

  public FakeCatalogGrpcService(FakeCatalog fake) {
    this.fake = fake;
  }

  @Override
  public Uni<GetItemForAuctionResponse> getItemForAuction(GetItemForAuctionRequest request) {
    return fake.answer(request);
  }

  /** Records the x-tenant-id header the client sent. */
  @ApplicationScoped
  public static class TenantRecorder implements ServerInterceptor {

    private static final Metadata.Key<String> TENANT = Metadata.Key.of("x-tenant-id", Metadata.ASCII_STRING_MARSHALLER);

    private final FakeCatalog fake;

    public TenantRecorder(FakeCatalog fake) {
      this.fake = fake;
    }

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
        ServerCall<ReqT, RespT> call, Metadata headers, ServerCallHandler<ReqT, RespT> next) {
      fake.recordTenant(headers.get(TENANT));
      return next.startCall(call, headers);
    }
  }
}
