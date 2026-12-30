package crabcraft.net.crabUtilities.media.audio;


import java.nio.file.Files;

public final class BinaryProvisionerRegressionTest {

  public static void main(String[] args) throws Exception {
    verifyRepeatedResolverFailuresAreDeduplicated();
    var x64 = BinaryProvisioner.platform("Linux", "amd64");
    var arm = BinaryProvisioner.platform("Linux", "aarch64");
    check(x64.url().endsWith("linux-x64"), "wrong x86 binary");
    check(arm.url().endsWith("linux-arm64"), "wrong ARM binary");
    check(BinaryProvisioner.platform("Windows", "amd64") == null, "Linux binary selected on Windows");
    var file = Files.createTempFile("crabutilities-sha256", ".bin");
    try {
      check(BinaryProvisioner.hasSha256(file,
          "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"),
        "empty file should match the known SHA-256 digest");
      check(!BinaryProvisioner.hasSha256(file,
          "0000000000000000000000000000000000000000000000000000000000000000"),
        "a mismatched SHA-256 digest must be rejected");
    } finally {
      Files.deleteIfExists(file);
    }
  }

  private static void verifyRepeatedResolverFailuresAreDeduplicated() {
    TrackResolver resolver = new TrackResolver(null);
    check(resolver.shouldLogFailure("https://example.invalid/live", "authentication required"),
      "the first resolver failure should be logged");
    check(!resolver.shouldLogFailure("https://example.invalid/live", "authentication required"),
      "an identical resolver failure should not be logged repeatedly");
    check(resolver.shouldLogFailure("https://example.invalid/live", "timed out"),
      "a changed resolver failure should be logged");
  }

  private static void check(boolean condition, String message) {
    if (!condition) throw new AssertionError(message);
  }
}
