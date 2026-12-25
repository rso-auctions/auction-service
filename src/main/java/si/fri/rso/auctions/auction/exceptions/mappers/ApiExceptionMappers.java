package si.fri.rso.auctions.auction.exceptions.mappers;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import io.quarkus.hibernate.validator.runtime.jaxrs.ResteasyReactiveViolationException;
import jakarta.validation.ConstraintViolation;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.NotSupportedException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.Response;
import java.util.stream.Collectors;
import org.jboss.resteasy.reactive.RestResponse;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;
import si.fri.rso.auctions.auction.clients.catalog.CatalogItemNotFoundException;
import si.fri.rso.auctions.auction.clients.catalog.CatalogUnavailableException;
import si.fri.rso.auctions.auction.exceptions.AuctionNotActiveException;
import si.fri.rso.auctions.auction.exceptions.AuctionNotFoundException;
import si.fri.rso.auctions.auction.exceptions.BidConflictException;
import si.fri.rso.auctions.auction.exceptions.BidTooLowException;
import si.fri.rso.auctions.auction.exceptions.InvalidAuctionException;
import si.fri.rso.auctions.auction.exceptions.ItemAlreadyInAuctionException;
import si.fri.rso.auctions.auction.exceptions.ItemNotApprovedException;
import si.fri.rso.auctions.auction.exceptions.NotItemOwnerException;
import si.fri.rso.auctions.auction.exceptions.OwnAuctionException;
import si.fri.rso.auctions.auction.exceptions.SchedulingDisabledException;
import si.fri.rso.auctions.auction.lib.dto.ErrorResponse;

/**
 * Turns domain and validation exceptions into REST responses with an {@link ErrorResponse} body. The codes are part of
 * the API, the same as catalog-service's where the meaning is the same; clients branch on them.
 */
public class ApiExceptionMappers {

  /** As long as the circuit breaker stays open after failures (CatalogClient's delay of 10 s). */
  static final String CATALOG_RETRY_AFTER_SECONDS = "10";

  @ServerExceptionMapper
  public RestResponse<ErrorResponse> auctionNotFound(AuctionNotFoundException e) {
    return error(RestResponse.Status.NOT_FOUND, "AUCTION_NOT_FOUND", e.getMessage());
  }

  @ServerExceptionMapper
  public RestResponse<ErrorResponse> itemNotFound(CatalogItemNotFoundException e) {
    return error(RestResponse.Status.NOT_FOUND, "ITEM_NOT_FOUND", "Item not found.");
  }

  @ServerExceptionMapper
  public RestResponse<ErrorResponse> notOwner(NotItemOwnerException e) {
    return error(RestResponse.Status.FORBIDDEN, "NOT_ITEM_OWNER", e.getMessage());
  }

  @ServerExceptionMapper
  public RestResponse<ErrorResponse> notApproved(ItemNotApprovedException e) {
    return error(RestResponse.Status.CONFLICT, "ITEM_NOT_APPROVED", e.getMessage());
  }

  @ServerExceptionMapper
  public RestResponse<ErrorResponse> alreadyInAuction(ItemAlreadyInAuctionException e) {
    return error(RestResponse.Status.CONFLICT, "ITEM_ALREADY_IN_AUCTION", e.getMessage());
  }

  @ServerExceptionMapper
  public RestResponse<ErrorResponse> invalidAuction(InvalidAuctionException e) {
    return error(RestResponse.Status.BAD_REQUEST, "VALIDATION_FAILED", e.getMessage());
  }

  @ServerExceptionMapper
  public RestResponse<ErrorResponse> auctionNotActive(AuctionNotActiveException e) {
    return error(RestResponse.Status.CONFLICT, "AUCTION_NOT_ACTIVE", e.getMessage());
  }

  @ServerExceptionMapper
  public RestResponse<ErrorResponse> ownAuction(OwnAuctionException e) {
    return error(RestResponse.Status.FORBIDDEN, "OWN_AUCTION", e.getMessage());
  }

  @ServerExceptionMapper
  public RestResponse<ErrorResponse> bidTooLow(BidTooLowException e) {
    return error(RestResponse.Status.CONFLICT, "BID_TOO_LOW", e.getMessage());
  }

  @ServerExceptionMapper
  public RestResponse<ErrorResponse> bidConflict(BidConflictException e) {
    return error(RestResponse.Status.CONFLICT, "BID_CONFLICT", e.getMessage());
  }

  /**
   * The operator paused scheduling for the tenant (rules file): a deliberate state of the tenant, not a failure of
   * the service, so 409 rather than 503, which clients and gateways would retry and alerts would count as an outage.
   */
  @ServerExceptionMapper
  public RestResponse<ErrorResponse> schedulingDisabled(SchedulingDisabledException e) {
    return error(RestResponse.Status.CONFLICT, "SCHEDULING_DISABLED", e.getMessage());
  }

  /**
   * catalog-service is down, too slow, or the circuit breaker is open: a temporary failure. The user keeps their
   * input and tries again; nothing was written. The cause stays in the log, not in the response.
   */
  @ServerExceptionMapper
  public RestResponse<ErrorResponse> catalogUnavailable(CatalogUnavailableException e) {
    return RestResponse.ResponseBuilder.create(
            RestResponse.Status.SERVICE_UNAVAILABLE,
            new ErrorResponse(
                "CATALOG_UNAVAILABLE", "The item cannot be checked right now. Try again in a few seconds."))
        .header(HttpHeaders.RETRY_AFTER, CATALOG_RETRY_AFTER_SECONDS)
        .build();
  }

  /**
   * Invalid request bodies or parameters (Bean Validation on the resource methods). Only violations of the request:
   * a violation found when an entity is written is a server error and stays a 500.
   */
  @ServerExceptionMapper
  public RestResponse<ErrorResponse> invalid(ResteasyReactiveViolationException e) {
    String message =
        e.getConstraintViolations().stream()
            .map(ApiExceptionMappers::describe)
            .sorted()
            .collect(Collectors.joining("; "));
    return error(RestResponse.Status.BAD_REQUEST, "VALIDATION_FAILED", message);
  }

  /**
   * A body that is no JSON, or JSON of the wrong shape (a string where a number belongs, a malformed UUID). The
   * message does not repeat the client's input. MismatchedInputException is named because Quarkus has its own
   * mapper for it, which would win over the more general one and echo the input.
   */
  @ServerExceptionMapper({JsonProcessingException.class, MismatchedInputException.class})
  public RestResponse<ErrorResponse> malformed(JsonProcessingException e) {
    return error(
        RestResponse.Status.BAD_REQUEST,
        "MALFORMED_REQUEST",
        "The request body is not valid JSON of the expected shape.");
  }

  /**
   * The JSON reader reports a body that is no JSON at all wrapped in a 400; other web exceptions keep their own
   * response.
   */
  @ServerExceptionMapper
  public Response webApplication(WebApplicationException e) {
    if (e.getResponse().getStatus() == 400 && e.getCause() instanceof JsonProcessingException cause) {
      return malformed(cause).toResponse();
    }
    return e.getResponse();
  }

  /** Unknown paths, and path parameters of the wrong type (an id that is no UUID). */
  @ServerExceptionMapper
  public RestResponse<ErrorResponse> notFound(NotFoundException e) {
    return error(RestResponse.Status.NOT_FOUND, "NOT_FOUND", "Not found.");
  }

  @ServerExceptionMapper
  public RestResponse<ErrorResponse> unsupportedMediaType(NotSupportedException e) {
    return error(RestResponse.Status.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", "The body must be JSON.");
  }

  /** "startingPrice: must be greater than or equal to 1.00", without the method and parameter names. */
  private static String describe(ConstraintViolation<?> violation) {
    String path = violation.getPropertyPath().toString();
    String field = path.substring(path.lastIndexOf('.') + 1);
    return field + ": " + violation.getMessage();
  }

  private static RestResponse<ErrorResponse> error(RestResponse.Status status, String code, String message) {
    // JSON also where the endpoint itself produces something else (the event stream of LiveAuctionResource).
    return RestResponse.ResponseBuilder.create(status, new ErrorResponse(code, message))
        .type(MediaType.APPLICATION_JSON_TYPE)
        .build();
  }
}
