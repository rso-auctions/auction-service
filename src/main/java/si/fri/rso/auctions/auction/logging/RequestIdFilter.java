package si.fri.rso.auctions.auction.logging;

import io.quarkus.vertx.http.runtime.filters.Filters;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import java.util.UUID;

/**
 * Puts the request's id into its log lines and into the answer, where a user can find it when reporting a problem.
 * The gateway makes the id (Envoy's x-request-id); a request that came without one gets its own. A Vert.x filter, not
 * a JAX-RS one, so it covers every HTTP endpoint.
 */
@ApplicationScoped
public class RequestIdFilter {

  static final String HEADER = "X-Request-Id";

  /** Before Quarkus' own handlers (authentication, routes), so that their log lines have the id too. */
  private static final int FIRST = 10_000;

  void register(@Observes Filters filters) {
    filters.register(
        request -> {
          String id = request.request().getHeader(HEADER);
          if (!LogContext.isValidRequestId(id)) {
            id = UUID.randomUUID().toString();
          }
          LogContext.put(LogContext.REQUEST_ID, id);
          request.response().putHeader(HEADER, id);
          request.next();
        },
        FIRST);
  }
}
