package si.fri.rso.auctions.auction.support;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Map;

/**
 * A fresh RSA key pair for each test run, so no signing key is stored in the repository. The service verifies tokens
 * with the public key ({@code quarkus.oidc.public-key}); {@link TestTokens} signs with the private key, which it reads
 * from the configuration ({@value #SIGNING_KEY_PROPERTY}). Applies to every {@code @QuarkusTest}.
 */
@QuarkusTestResource(value = TestTokenKeys.class, restrictToAnnotatedClass = false)
public class TestTokenKeys implements QuarkusTestResourceLifecycleManager {

  public static final String SIGNING_KEY_PROPERTY = "rso.test.token-signing-key";

  @Override
  public Map<String, String> start() {
    KeyPair keys;
    try {
      KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
      generator.initialize(2048);
      keys = generator.generateKeyPair();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
    Base64.Encoder base64 = Base64.getEncoder();
    return Map.of(
        "quarkus.oidc.public-key", base64.encodeToString(keys.getPublic().getEncoded()),
        SIGNING_KEY_PROPERTY, base64.encodeToString(keys.getPrivate().getEncoded()));
  }

  @Override
  public void stop() {}
}
