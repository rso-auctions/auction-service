package si.fri.rso.auctions.auction.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import si.fri.rso.auctions.auction.rules.RulesRegistry;

/**
 * Writes the rules file of the test profile (%test.rso.rules.path) and loads it at once instead of waiting for the
 * next poll. Written to a temporary file and moved, so a poll never reads half a file.
 */
public final class RulesFiles {

  public static final Path PATH = Path.of("target/test-rules/rules.yaml");

  private RulesFiles() {}

  public static boolean write(RulesRegistry registry, String yaml) {
    try {
      Files.createDirectories(PATH.getParent());
      Path tmp = Files.createTempFile(PATH.getParent(), "rules", ".tmp");
      Files.writeString(tmp, yaml);
      Files.move(tmp, PATH, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return registry.reload();
  }

  /** Back to the configured rules; every test class that writes the file calls it afterwards. */
  public static void remove(RulesRegistry registry) {
    try {
      Files.deleteIfExists(PATH);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    registry.reload();
  }
}
