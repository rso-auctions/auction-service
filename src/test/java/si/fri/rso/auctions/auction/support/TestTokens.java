package si.fri.rso.auctions.auction.support;

import io.smallrye.jwt.build.Jwt;
import io.smallrye.jwt.build.JwtClaimsBuilder;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.eclipse.microprofile.config.ConfigProvider;

/**
 * Access tokens shaped like Keycloak's for the client auction-web (issuer, aud rso-api, {@code tenant} claim, realm
 * roles in {@code realm_access.roles}), signed with the key of {@link TestTokenKeys}. Each method changes one part,
 * so a test can make exactly the token it needs.
 */
public final class TestTokens {

  public static final String ISSUER = "https://keycloak.test/auth/realms/rso-auctions";

  private String subject = "user-1";
  private String issuer = ISSUER;
  private String audience = "rso-api";
  private Object tenant = "avto";
  private Set<String> roles = Set.of();
  private Instant expiresAt = Instant.now().plusSeconds(300);

  private TestTokens() {}

  /** A valid token of user-1 in tenant avto, without roles. */
  public static TestTokens user() {
    return new TestTokens();
  }

  public TestTokens subject(String subject) {
    this.subject = subject;
    return this;
  }

  public TestTokens issuer(String issuer) {
    this.issuer = issuer;
    return this;
  }

  public TestTokens audience(String audience) {
    this.audience = audience;
    return this;
  }

  /** The {@code tenant} claim; {@code null} leaves it out. */
  public TestTokens tenant(String tenant) {
    this.tenant = tenant;
    return this;
  }

  /** A {@code tenant} claim of another JSON type, e.g. a list (a Keycloak attribute with several values). */
  public TestTokens tenantClaim(Object tenant) {
    this.tenant = tenant;
    return this;
  }

  public TestTokens roles(String... roles) {
    this.roles = Set.of(roles);
    return this;
  }

  public TestTokens expiresAt(Instant expiresAt) {
    this.expiresAt = expiresAt;
    return this;
  }

  public String sign() {
    JwtClaimsBuilder claims =
        Jwt.issuer(issuer)
            .subject(subject)
            .audience(audience)
            .issuedAt(expiresAt.minusSeconds(300))
            .expiresAt(expiresAt)
            .claim("azp", "auction-web")
            .claim("realm_access", Map.of("roles", List.copyOf(roles)));
    if (tenant != null) {
      claims.claim("tenant", tenant);
    }
    return claims.jws().keyId("test").sign(signingKey());
  }

  private static PrivateKey signingKey() {
    String encoded =
        ConfigProvider.getConfig().getValue(TestTokenKeys.SIGNING_KEY_PROPERTY, String.class);
    try {
      return KeyFactory.getInstance("RSA")
          .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(encoded)));
    } catch (Exception e) {
      throw new IllegalStateException("Cannot read the test signing key", e);
    }
  }
}
