package si.fri.rso.auctions.auction.rules;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import io.quarkus.runtime.StartupEvent;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Level;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;
import si.fri.rso.auctions.auction.tenancy.TenantRegistry;

/**
 * The auction rules of every tenant, the feature flags and the application's log level, changeable while the service
 * runs. The values of application.properties (and the environment) are the base; the optional rules file
 * ({@code rso.rules.path}, in the cluster a ConfigMap mounted as a directory) overrides them for all tenants and per
 * tenant. The file is read at startup and then every {@code rso.rules.refresh}; a changed file takes effect without a
 * restart, a file that cannot be read or makes no sense is logged and the last good rules stay in force.
 *
 * <p>The file is polled instead of watched: Kubernetes updates a mounted ConfigMap by swapping a symlink, which file
 * watchers often miss, and kubelet needs up to about a minute to sync it anyway.
 */
@ApplicationScoped
public class RulesRegistry {

  private static final Logger LOG = Logger.getLogger(RulesRegistry.class);
  /** The category the rules file's logLevel sets: all of the project's own code. */
  static final String APP_LOGGER = "si.fri.rso";
  /** TRACE is left out: Quarkus' build-time minimum level (DEBUG) drops it anyway. */
  private static final Map<String, Level> LOG_LEVELS =
      Map.of(
          "ERROR", org.jboss.logmanager.Level.ERROR,
          "WARN", org.jboss.logmanager.Level.WARN,
          "INFO", org.jboss.logmanager.Level.INFO,
          "DEBUG", org.jboss.logmanager.Level.DEBUG);
  static final String BUILT_IN = "built-in";

  private final Optional<Path> path;
  private final AuctionRules base;
  private final TenantRegistry tenants;
  // Unknown and repeated keys are refused (a typo must not be ignored silently). Decimals stay exact, with their
  // scale: amounts are checked for at most two decimals, which doubles would blur.
  private final ObjectMapper yaml =
      new ObjectMapper(new YAMLFactory().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION))
          .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
          .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
          .setNodeFactory(JsonNodeFactory.withExactBigDecimals(true));
  // Held for the life of the service, so the level set on it is not lost with a collected logger.
  private final java.util.logging.Logger appLogger = java.util.logging.Logger.getLogger(APP_LOGGER);
  private final Level configuredLevel;

  private volatile Snapshot current;
  /** Hash of the file content last looked at, good or bad: unchanged content is neither parsed nor logged again. */
  private String seenHash;

  /** The rules in force: per tenant, with the version (hash of the file, or built-in) and when they were loaded. */
  record Snapshot(String version, Instant loadedAt, Map<String, AuctionRules> byTenant) {}

  public RulesRegistry(
      TenantRegistry tenants,
      @ConfigProperty(name = "rso.rules.path") Optional<Path> path,
      @ConfigProperty(name = "rso.auctions.min-duration") Duration minDuration,
      @ConfigProperty(name = "rso.auctions.max-duration") Duration maxDuration,
      @ConfigProperty(name = "rso.auctions.max-start-delay") Duration maxStartDelay,
      @ConfigProperty(name = "rso.auctions.soft-close") Duration softClose,
      @ConfigProperty(name = "rso.auctions.scheduling-enabled") boolean schedulingEnabled,
      @ConfigProperty(name = "rso.auctions.bid-increments") List<String> bidIncrements) {
    this.tenants = tenants;
    this.path = path;
    this.base =
        new AuctionRules(
                minDuration,
                maxDuration,
                maxStartDelay,
                softClose,
                schedulingEnabled,
                parseIncrements(bidIncrements))
            .validated();
    this.configuredLevel = appLogger.getLevel();
    this.current = snapshot(BUILT_IN, null);
  }

  void onStart(@Observes StartupEvent event) {
    reload();
  }

  @Scheduled(
      every = "${rso.rules.refresh}",
      delayed = "${rso.rules.refresh}",
      concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
  void refresh() {
    reload();
  }

  /** The rules of a tenant. Every known tenant has them; an unknown one is a bug of the caller. */
  public AuctionRules forTenant(String tenantId) {
    AuctionRules rules = current.byTenant().get(tenantId);
    if (rules == null) {
      throw new IllegalArgumentException("unknown tenant " + tenantId);
    }
    return rules;
  }

  /** One tenant's rules together with the version they belong to, read from the same snapshot. */
  public record Versioned(String version, AuctionRules rules) {}

  public Versioned forTenantWithVersion(String tenantId) {
    Snapshot snapshot = current;
    AuctionRules rules = snapshot.byTenant().get(tenantId);
    if (rules == null) {
      throw new IllegalArgumentException("unknown tenant " + tenantId);
    }
    return new Versioned(snapshot.version(), rules);
  }

  /** Version of the rules in force: the first characters of the file's SHA-256, or built-in without a file. */
  public String version() {
    return current.version();
  }

  /**
   * Reads the rules file again if it changed. Returns whether new rules are now in force. A missing file means no
   * overrides: the base rules and the configured log level apply again.
   */
  public synchronized boolean reload() {
    if (path.isEmpty()) {
      return false;
    }
    byte[] content;
    try {
      content = Files.readAllBytes(path.get());
    } catch (NoSuchFileException e) {
      return useBuiltIn();
    } catch (IOException e) {
      LOG.errorf("Rules file %s cannot be read (%s); rules %s stay in force", path.get(), e, current.version());
      return false;
    }
    String hash = sha256(content);
    if (hash.equals(seenHash)) {
      return false;
    }
    seenHash = hash;
    String version = hash.substring(0, 12);
    try {
      // An empty file, or one with only comments, has no overrides.
      JsonNode tree = yaml.readTree(content);
      RulesFile file =
          tree == null || tree.isMissingNode() || tree.isNull() ? null : yaml.treeToValue(tree, RulesFile.class);
      Snapshot next = snapshot(version, file);
      applyLogLevel(file == null ? null : file.logLevel());
      current = next;
      LOG.infof("Rules %s loaded from %s", version, path.get());
      return true;
    } catch (IOException | RuntimeException e) {
      // Any failure, also an unforeseen one: a bad file must never stop the service, at startup neither.
      String reason = e instanceof JsonProcessingException json ? describe(json) : String.valueOf(e.getMessage());
      if (!(e instanceof IOException || e instanceof IllegalArgumentException)) {
        LOG.debugf(e, "Rules file %s: unexpected failure", path.get());
        reason = e.getClass().getSimpleName() + ": " + reason;
      }
      LOG.errorf("Rules file %s (version %s) refused: %s; rules %s stay in force", path.get(), version, reason,
          current.version());
      return false;
    }
  }

  /** Jackson's own message quotes the whole file; its short form and the line (when known) are enough. */
  private static String describe(JsonProcessingException e) {
    int line = e.getLocation() == null ? -1 : e.getLocation().getLineNr();
    return e.getOriginalMessage() + (line > 0 ? " (line " + line + ")" : "");
  }

  private boolean useBuiltIn() {
    if (BUILT_IN.equals(current.version())) {
      return false;
    }
    seenHash = null;
    applyLogLevel(null);
    current = snapshot(BUILT_IN, null);
    LOG.infof("Rules file %s is gone; the configured rules apply again", path.get());
    return true;
  }

  private Snapshot snapshot(String version, RulesFile file) {
    AuctionRules defaults = base;
    Map<String, RulesFile.Override> perTenant = Map.of();
    if (file != null) {
      if (file.defaults() != null) {
        defaults = file.defaults().applyTo(base);
      }
      if (file.tenants() != null) {
        perTenant = file.tenants();
        for (String tenant : perTenant.keySet()) {
          if (!tenants.isKnown(tenant)) {
            throw new IllegalArgumentException("unknown tenant " + tenant + " (known: " + tenants.ids() + ")");
          }
        }
      }
    }
    Map<String, AuctionRules> byTenant = new LinkedHashMap<>();
    for (String tenant : tenants.ids()) {
      RulesFile.Override own = perTenant.get(tenant);
      AuctionRules rules = own == null ? defaults : own.applyTo(defaults);
      try {
        byTenant.put(tenant, rules.validated());
      } catch (IllegalArgumentException e) {
        throw new IllegalArgumentException(tenant + ": " + e.getMessage());
      }
    }
    return new Snapshot(version, Instant.now(), Map.copyOf(byTenant));
  }

  private void applyLogLevel(String level) {
    if (level == null) {
      appLogger.setLevel(configuredLevel);
      return;
    }
    String name = level.strip().toUpperCase(java.util.Locale.ROOT);
    Level parsed = LOG_LEVELS.get(name);
    if (parsed == null) {
      throw new IllegalArgumentException("logLevel must be one of ERROR, WARN, INFO, DEBUG, not " + level);
    }
    appLogger.setLevel(parsed);
  }

  /** "0:1,100:5" from application.properties: from-price and step, in ascending order. */
  private static List<BidIncrement> parseIncrements(List<String> entries) {
    List<BidIncrement> increments = new ArrayList<>();
    for (String entry : entries) {
      String[] parts = entry.split(":");
      if (parts.length != 2) {
        throw new IllegalArgumentException("rso.auctions.bid-increments: expected from:step, not " + entry);
      }
      increments.add(new BidIncrement(new BigDecimal(parts[0].strip()), new BigDecimal(parts[1].strip())));
    }
    return increments;
  }

  private static String sha256(byte[] content) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
