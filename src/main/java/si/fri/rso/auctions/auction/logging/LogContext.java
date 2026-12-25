package si.fri.rso.auctions.auction.logging;

import java.util.regex.Pattern;
import org.jboss.logging.MDC;

/**
 * What every log line of a request carries besides its message (the MDC, in the JSON output the object "mdc"). Quarkus
 * keeps it with the request, also when that moves between threads.
 */
public final class LogContext {

  /** Set wherever the current tenant is set. */
  public static final String TENANT = "tenant";

  /** The same in the logs of the gateway and both services, so one request can be followed through all of them. */
  public static final String REQUEST_ID = "requestId";

  /** Envoy sends a UUID. Anything else could be a client's attempt to write into the logs. */
  private static final Pattern VALID_REQUEST_ID = Pattern.compile("[A-Za-z0-9-]{1,64}");

  private LogContext() {}

  /** Sets a value for the following log lines; {@code null} removes it. */
  public static void put(String key, String value) {
    if (value == null) {
      MDC.remove(key);
    } else {
      MDC.put(key, value);
    }
  }

  /** Puts the tenant into the log lines until it is closed, for work outside requests that logs its own failures. */
  public static Scope withTenant(String tenantId) {
    String previous = (String) MDC.get(TENANT);
    put(TENANT, tenantId);
    return () -> put(TENANT, previous);
  }

  /** Closing it brings back what was there before. */
  public interface Scope extends AutoCloseable {
    @Override
    void close();
  }

  public static String requestId() {
    return (String) MDC.get(REQUEST_ID);
  }

  public static boolean isValidRequestId(String id) {
    return id != null && VALID_REQUEST_ID.matcher(id).matches();
  }
}
