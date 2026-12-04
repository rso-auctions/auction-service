package si.fri.rso.auctions.auction.clients.catalog;

import io.grpc.Status;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Duration;
import java.util.Deque;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import si.fri.rso.auctions.contracts.catalog.v1.GetItemForAuctionRequest;
import si.fri.rso.auctions.contracts.catalog.v1.GetItemForAuctionResponse;
import si.fri.rso.auctions.contracts.catalog.v1.ItemForAuction;
import si.fri.rso.auctions.contracts.catalog.v1.ItemStatus;

/** State of {@link FakeCatalogGrpcService}: the answers to give, the calls received. */
@ApplicationScoped
public class FakeCatalog {

  private final Deque<Function<GetItemForAuctionRequest, Uni<GetItemForAuctionResponse>>> answers =
      new ConcurrentLinkedDeque<>();
  private volatile Function<GetItemForAuctionRequest, Uni<GetItemForAuctionResponse>> defaultAnswer =
      FakeCatalog::approvedItem;
  private final AtomicInteger calls = new AtomicInteger();
  private volatile String lastTenant;

  public void reset() {
    answers.clear();
    defaultAnswer = FakeCatalog::approvedItem;
    calls.set(0);
    lastTenant = null;
  }

  /** Answers the next call with this, then goes on with the default. */
  public void thenAnswer(Function<GetItemForAuctionRequest, Uni<GetItemForAuctionResponse>> answer) {
    answers.add(answer);
  }

  public void alwaysAnswer(Function<GetItemForAuctionRequest, Uni<GetItemForAuctionResponse>> answer) {
    defaultAnswer = answer;
  }

  public int calls() {
    return calls.get();
  }

  public String lastTenant() {
    return lastTenant;
  }

  void recordTenant(String tenant) {
    lastTenant = tenant;
  }

  Uni<GetItemForAuctionResponse> answer(GetItemForAuctionRequest request) {
    calls.incrementAndGet();
    Function<GetItemForAuctionRequest, Uni<GetItemForAuctionResponse>> answer = answers.poll();
    return (answer != null ? answer : defaultAnswer).apply(request);
  }

  public static Uni<GetItemForAuctionResponse> approvedItem(GetItemForAuctionRequest request) {
    return Uni.createFrom()
        .item(
            GetItemForAuctionResponse.newBuilder()
                .setItem(
                    ItemForAuction.newBuilder()
                        .setItemId(request.getItemId())
                        .setSellerId("seller-1")
                        .setTitle("Golf")
                        .setCategoryCode("VEHICLES")
                        .setStatus(ItemStatus.ITEM_STATUS_APPROVED)
                        .setThumbnailUrl("https://img.example/golf.jpg"))
                .build());
  }

  public static Function<GetItemForAuctionRequest, Uni<GetItemForAuctionResponse>> fail(Status status) {
    return request -> Uni.createFrom().failure(status.asRuntimeException());
  }

  public static Function<GetItemForAuctionRequest, Uni<GetItemForAuctionResponse>> slow(Duration delay) {
    return request -> approvedItem(request).onItem().delayIt().by(delay);
  }
}
