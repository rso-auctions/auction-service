package si.fri.rso.auctions.auction.clients.catalog;

import io.grpc.Metadata;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.MetadataUtils;
import io.quarkus.grpc.GrpcClient;
import io.smallrye.faulttolerance.api.CircuitBreakerName;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.faulttolerance.CircuitBreaker;
import org.eclipse.microprofile.faulttolerance.Fallback;
import org.eclipse.microprofile.faulttolerance.Retry;
import org.eclipse.microprofile.faulttolerance.exceptions.CircuitBreakerOpenException;
import org.jboss.logging.Logger;
import si.fri.rso.auctions.auction.logging.LogContext;
import si.fri.rso.auctions.auction.tenancy.TenantContext;
import si.fri.rso.auctions.contracts.catalog.v1.CatalogServiceGrpc.CatalogServiceBlockingStub;
import si.fri.rso.auctions.contracts.catalog.v1.GetItemForAuctionRequest;
import si.fri.rso.auctions.contracts.catalog.v1.ItemForAuction;

/**
 * gRPC client of catalog-service ({@code rso.auctions.catalog.v1.CatalogService}). Calls go to every catalog pod in
 * turn (Stork, DNS of the headless Service, round robin) and carry the current tenant in {@code x-tenant-id}.
 *
 * <p>Blocking: it uses a blocking stub and waits between retries on the calling thread, so it must run on a worker
 * thread (REST resources without reactive return types, {@code @Blocking} handlers), never on a Vert.x event loop.
 *
 * <p>Fault tolerance, from the inside out:
 *
 * <ul>
 *   <li><b>deadline</b> per attempt ({@code rso.catalog.grpc.deadline}), sent to the server, which stops working on
 *       a call nobody waits for any more;
 *   <li><b>circuit breaker</b>: when at least half of the last 10 attempts failed, calls fail at once for 10 s
 *       instead of piling up on a sick service, then a few trial calls decide whether it closes again;
 *   <li><b>retry</b>: two more attempts, 100 ms apart with jitter, only for failures that may pass (the call only
 *       reads, so repeating it is safe); a missing item is an answer and is not retried. No new attempt starts once
 *       the call has taken 3 s, so a call takes at most about 3 s plus one deadline;
 *   <li><b>fallback</b>: every failure of catalog-service becomes {@link CatalogUnavailableException}. There is no
 *       sensible substitute for item data that must be current, so the fallback fails fast with a clear error
 *       instead of a default value.
 * </ul>
 */
@ApplicationScoped
public class CatalogClient {

  static final String CIRCUIT_BREAKER = "catalog";

  private static final Logger LOG = Logger.getLogger(CatalogClient.class);
  private static final Metadata.Key<String> TENANT_HEADER =
      Metadata.Key.of("x-tenant-id", Metadata.ASCII_STRING_MARSHALLER);
  /** The HTTP request's id, so its log lines in catalog-service can be found, too. */
  private static final Metadata.Key<String> REQUEST_ID_HEADER =
      Metadata.Key.of("x-request-id", Metadata.ASCII_STRING_MARSHALLER);

  private final CatalogServiceBlockingStub stub;
  private final TenantContext tenantContext;
  private final Duration deadline;

  public CatalogClient(
      @GrpcClient("catalog") CatalogServiceBlockingStub stub,
      TenantContext tenantContext,
      @ConfigProperty(name = "rso.catalog.grpc.deadline", defaultValue = "1s") Duration deadline) {
    this.stub = stub;
    this.tenantContext = tenantContext;
    this.deadline = deadline;
  }

  /**
   * Item data for scheduling an auction, for the current tenant.
   *
   * @throws CatalogItemNotFoundException if the tenant has no such item
   * @throws CatalogUnavailableException if catalog-service cannot answer now
   */
  @Fallback(
      fallbackMethod = "catalogUnavailable",
      applyOn = {CatalogUnavailableException.class, CircuitBreakerOpenException.class})
  @Retry(maxRetries = 2, delay = 100, jitter = 50, maxDuration = 3000, retryOn = CatalogUnavailableException.class)
  @CircuitBreaker(
      requestVolumeThreshold = 10,
      failureRatio = 0.5,
      delay = 10_000,
      successThreshold = 2,
      failOn = CatalogUnavailableException.class)
  @CircuitBreakerName(CIRCUIT_BREAKER)
  public CatalogItem getItemForAuction(UUID itemId) {
    String tenantId =
        tenantContext.getTenantId().orElseThrow(() -> new IllegalStateException("No tenant for the catalog call."));
    Metadata headers = new Metadata();
    headers.put(TENANT_HEADER, tenantId);
    if (LogContext.requestId() != null) {
      headers.put(REQUEST_ID_HEADER, LogContext.requestId());
    }
    try {
      ItemForAuction item =
          stub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers))
              .withDeadlineAfter(deadline.toMillis(), TimeUnit.MILLISECONDS)
              .getItemForAuction(GetItemForAuctionRequest.newBuilder().setItemId(itemId.toString()).build())
              .getItem();
      return toItem(item);
    } catch (StatusRuntimeException e) {
      throw translate(e, itemId);
    }
  }

  /** The fallback: fail fast with one exception type, whatever went wrong on the way (kept as the cause). */
  CatalogItem catalogUnavailable(UUID itemId, Throwable cause) {
    if (cause instanceof CircuitBreakerOpenException) {
      LOG.warn("catalog-service is not called: circuit breaker open"); // an alert looks for this line (platform)
    }
    throw new CatalogUnavailableException("catalog-service is unavailable, try again later.", cause);
  }

  private static RuntimeException translate(StatusRuntimeException e, UUID itemId) {
    return switch (e.getStatus().getCode()) {
      case NOT_FOUND -> new CatalogItemNotFoundException(itemId);
      // Failures of catalog-service or the network: retried, counted by the circuit breaker.
      case UNAVAILABLE, DEADLINE_EXCEEDED, RESOURCE_EXHAUSTED, ABORTED, INTERNAL, UNKNOWN, CANCELLED -> {
        LOG.warnf("catalog-service call failed: %s", e.getStatus());
        yield new CatalogUnavailableException("catalog-service call failed: " + e.getStatus().getCode(), e);
      }
      // INVALID_ARGUMENT, UNIMPLEMENTED, ...: this service sent a wrong call, repeating it does not help.
      default -> new IllegalStateException("catalog-service rejected the call: " + e.getStatus(), e);
    };
  }

  private static CatalogItem toItem(ItemForAuction item) {
    return new CatalogItem(
        UUID.fromString(item.getItemId()),
        item.getSellerId(),
        item.getTitle(),
        item.getCategoryCode(),
        toStatus(item.getStatus()),
        item.getThumbnailUrl().isEmpty() ? null : item.getThumbnailUrl());
  }

  private static CatalogItemStatus toStatus(si.fri.rso.auctions.contracts.catalog.v1.ItemStatus status) {
    return switch (status) {
      case ITEM_STATUS_DRAFT -> CatalogItemStatus.DRAFT;
      case ITEM_STATUS_PENDING_REVIEW -> CatalogItemStatus.PENDING_REVIEW;
      case ITEM_STATUS_APPROVED -> CatalogItemStatus.APPROVED;
      case ITEM_STATUS_REJECTED -> CatalogItemStatus.REJECTED;
      case ITEM_STATUS_IN_AUCTION -> CatalogItemStatus.IN_AUCTION;
      case ITEM_STATUS_SOLD -> CatalogItemStatus.SOLD;
      case ITEM_STATUS_UNSPECIFIED, UNRECOGNIZED -> CatalogItemStatus.UNKNOWN;
    };
  }
}
