package crabcraft.net.crabUtilities.media.audio;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class BinaryProvisionerRegressionTest {

  public static void main(String[] args) throws Exception {
    verifyRepeatedResolverFailuresAreDeduplicated();
    verifyPublishedChecksumsAreParsed();
    verifyDenoRuntime();
    verifyDenoArchive();
    var x64 = BinaryProvisioner.platform("Linux", "amd64");
    var arm = BinaryProvisioner.platform("Linux", "aarch64");
    check(x64.ytDlpAsset().equals("yt-dlp_linux") && x64.ffmpeg().url().endsWith("linux-x64"), "wrong x86 binaries");
    check(arm.ytDlpAsset().equals("yt-dlp_linux_aarch64") && arm.ffmpeg().url().endsWith("linux-arm64"), "wrong ARM binaries");
    check(x64.deno().url().endsWith("/deno-x86_64-unknown-linux-gnu.zip")
        && arm.deno().url().endsWith("/deno-aarch64-unknown-linux-gnu.zip")
        && !x64.deno().sha256().equals(arm.deno().sha256()), "incorrect Deno release assets");
    check(BinaryProvisioner.platform("Windows", "amd64") == null, "Linux binary selected on Windows");
    check(!BinaryProvisioner.isSelfExtractionError("Failed to extract video URL"),
      "ordinary provider failure would run the entire extraction three times");
    check(BinaryProvisioner.isSelfExtractionError("[PYI-123:ERROR] Failed to extract lib"),
      "transient onefile unpacking error was not recognised");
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

  private static void verifyDenoRuntime() throws Exception {
    check(BinaryProvisioner.supportedDeno("deno 2.3.0 (stable, release, x86_64-unknown-linux-gnu)\nv8 13")
        && BinaryProvisioner.supportedDeno("deno 2.10.2"), "supported Deno rejected");
    check(!BinaryProvisioner.supportedDeno("deno 2.2.99")
        && !BinaryProvisioner.supportedDeno("deno 1.46.3")
        && !BinaryProvisioner.supportedDeno("node 24.0.0"), "incompatible Deno on PATH accepted");

    var calls = new AtomicInteger();
    var extractor = new BinaryProvisioner.Extractor("yt-dlp", () -> {
      calls.incrementAndGet();
      return "deno:/test/deno";
    });
    for (String choice : new String[]{"node", "deno", "deno:/custom/deno", "node:/custom/node"}) {
      check(extractor.runtime(choice).equals(choice), "explicit runtime replaced");
    }
    check(calls.get() == 0, "explicit runtime triggered automatic setup");
    try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
      var tasks = IntStream.range(0, 12)
        .mapToObj(i -> threads.submit(() -> extractor.runtime(i % 2 == 0 ? "" : "auto"))).toList();
      for (var task : tasks) check(task.get().equals("deno:/test/deno"), "automatic runtime not shared");
    }
    check(calls.get() == 1, "Deno installation raced another lookup");
    check(extractor.runtime("node").equals("node"), "runtime override after reload ignored");
  }

  private static void verifyDenoArchive() throws IOException {
    var download = new BinaryProvisioner.Download("https://example.invalid/deno.zip",
      "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"); // SHA-256 of abc
    var binary = new ByteArrayOutputStream();
    check(download.copyTo(archive("deno", "abc"), binary) && binary.toString().equals("abc"),
      "verified executable was not extracted");
    check(!download.copyTo(archive("deno", "altered"), OutputStream.nullOutputStream()),
      "modified Deno binary accepted");
    binary.reset();
    try {
      download.copyTo(archive("../deno", "abc"), binary);
      throw new AssertionError("unexpected archive path accepted");
    } catch (IOException expected) {
      check(binary.size() == 0, "unexpected archive entry was written");
    }
  }

  private static ByteArrayInputStream archive(String name, String data) throws IOException {
    var bytes = new ByteArrayOutputStream();
    try (var zip = new ZipOutputStream(bytes)) {
      zip.putNextEntry(new ZipEntry(name));
      zip.write(data.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }
    return new ByteArrayInputStream(bytes.toByteArray());
  }

  private static void verifyPublishedChecksumsAreParsed() {
    String expected = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    String checksums = """
      # yt-dlp release checksums
      0000000000000000000000000000000000000000000000000000000000000000  yt-dlp
      %s  yt-dlp_linux
      """.formatted(expected.toUpperCase());
    check(expected.equals(BinaryProvisioner.publishedSha256(checksums, "yt-dlp_linux")),
      "the latest Linux binary checksum should be parsed and normalised");
    check(BinaryProvisioner.publishedSha256(checksums, "missing") == null,
      "a missing release asset must not inherit another asset's checksum");
    check(BinaryProvisioner.publishedSha256("not-a-digest  yt-dlp_linux", "yt-dlp_linux") == null,
      "an invalid published checksum must be rejected");
  }

  private static void verifyRepeatedResolverFailuresAreDeduplicated() {
    TrackResolver resolver = new TrackResolver(null, null, null, null);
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
