package crabcraft.net.crabUtilities.media.audio;

import com.google.common.base.Supplier;
import com.google.common.base.Suppliers;
import crabcraft.net.crabUtilities.media.MediaFeature;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.zip.ZipInputStream;

/** Find operator-managed media tools first, then install verified binaries in the plugin directory. */
public final class BinaryProvisioner {
  private static final String DENO_RELEASE = "https://github.com/denoland/deno/releases/download/v2.9.10/";
  // From deno-<arch>-unknown-linux-gnu.sha256sum. Verify the executable on install and every restart.
  private static final String DENO_SHA256_AMD64 =
    "33a65bff89cc744cdd766078f37b5076e0b1f3b1b3b0c18d1ef1c0025c0638c2";
  private static final String DENO_SHA256_ARM64 =
    "a72e11920836981a83b020911a006e95c6c61c68bbb5314f48a48c3312b9fba5";
  private static final Pattern DENO_VERSION = Pattern.compile("^deno (\\d{1,6})\\.(\\d{1,6})\\.\\d+\\b");
  private static final String YT_DLP_LATEST_RELEASE =
    "https://github.com/yt-dlp/yt-dlp/releases/latest/download/";
  private static final String YT_DLP_CHECKSUMS = "SHA2-256SUMS";
  private static final int MAX_CHECKSUM_BYTES = 64 * 1024;
  private static final long MAX_BINARY_BYTES = 256L * 1024 * 1024;
  private static final String FFMPEG_URL_AMD64 =
    "https://github.com/eugeneware/ffmpeg-static/releases/download/b6.1.1/ffmpeg-linux-x64";
  private static final String FFMPEG_SHA256_AMD64 =
    "e7e7fb30477f717e6f55f9180a70386c62677ef8a4d4d1a5d948f4098aa3eb99";
  private static final String FFMPEG_URL_ARM64 =
    "https://github.com/eugeneware/ffmpeg-static/releases/download/b6.1.1/ffmpeg-linux-arm64";
  private static final String FFMPEG_SHA256_ARM64 =
    "6bb182d0d75d23028db82e9e4f723ca69b853d055698486e6984ddb2c06fb8ce";

  private static final Platform PLATFORM = platform(System.getProperty("os.name", ""), System.getProperty("os.arch", ""));

  enum Tool {
    FFMPEG("ffmpeg", "-version"), YT_DLP("yt-dlp", "--version"), DENO("deno", "--version");

    final String command;
    final String versionFlag;

    Tool(String command, String versionFlag) {
      this.command = command;
      this.versionFlag = versionFlag;
    }
  }

  /** Both pipelines share a single Deno check, even when a lookup races startup. */
  record Extractor(String path, Path tempDirectory, Supplier<String> automaticRuntime) {
    Extractor {
      automaticRuntime = Suppliers.memoize(automaticRuntime);
    }

    String runtime(String setting) {
      return setting.isBlank() || setting.equalsIgnoreCase("auto") ? automaticRuntime.get() : setting;
    }
  }

  private final Extractor extractor;
  private final String ffmpegPath;
  private final Path bin;
  private final Path ytDlpTemp;
  private String cachedDigest;

  public BinaryProvisioner() {
    var feature = MediaFeature.get();
    var settings = feature.getMediaConfig().providers();
    Path media = feature.getDataFolder().toPath().toAbsolutePath().normalize();
    bin = media.resolve("bin");
    ytDlpTemp = media.resolve("yt-dlp-tmp");
    ffmpegPath = resolve(Tool.FFMPEG, settings.ffmpegPath());
    String ytDlpPath = ffmpegPath == null ? null : resolve(Tool.YT_DLP, settings.ytDlpPath());
    extractor = ytDlpPath == null ? null : new Extractor(ytDlpPath, ytDlpTemp, this::resolveDeno);
    if (ffmpegPath == null) {
      MediaFeature.error("Media playback needs FFmpeg. Check media.providers.ffmpeg-path in modules/media.yml.");
    } else if (ytDlpPath == null) {
      MediaFeature.warn("Only cached tracks and direct audio files can play. Check media.providers.yt-dlp-path in modules/media.yml.");
    } else {
      MediaFeature.info("Audio binaries ready (yt-dlp={}, ffmpeg={})", ytDlpPath, ffmpegPath);
    }
  }

  Extractor extractor() { return extractor; }
  public String getYtDlpPath() { return extractor == null ? null : extractor.path(); }
  public String getFfmpegPath() { return ffmpegPath; }

  private String resolveDeno() {
    String path = resolve(Tool.DENO, "auto");
    if (path == null) {
      MediaFeature.warn("Deno unavailable. For YouTube, install Deno 2.3+ or configure media.providers.yt-dlp-js-runtime.");
      return "";
    }
    MediaFeature.info("YouTube JavaScript runtime ready (Deno: {})", path);
    return path.equals("deno") ? "deno" : "deno:" + path;
  }

  private String resolve(Tool tool, String setting) {
    boolean auto = "auto".equalsIgnoreCase(setting);
    if (!auto && !setting.isBlank()) return verify(setting, tool) ? setting : null;
    if (verify(tool.command, tool)) return tool.command;
    if (!auto || PLATFORM == null || Thread.currentThread().isInterrupted()) return null;

    Path path = bin.resolve(tool.command).toAbsolutePath();
    Download pinned = switch (tool) {
      case DENO -> PLATFORM.deno();
      case FFMPEG -> PLATFORM.ffmpeg();
      case YT_DLP -> null;
    };
    String expected = pinned == null ? readStoredSha256(bin.resolve("yt-dlp.sha256")) : pinned.sha256();
    if (expected != null && hasSha256(path, expected) && verify(path.toString(), tool)) {
      if (tool == Tool.YT_DLP) cachedDigest = expected;
      return path.toString();
    }
    Download download = pinned == null ? latestYtDlpDownload() : pinned;
    if (download == null || !install(download, path, tool)) return null;
    if (tool == Tool.YT_DLP) storeSha256(bin.resolve("yt-dlp.sha256"), download.sha256());
    return path.toString();
  }

  /** Check at startup, after playback is ready. Never replace PATH or administrator-managed tools. */
  void refreshCachedExtractor() {
    if (cachedDigest == null) return;
    Path checksum = bin.resolve("yt-dlp.sha256");
    long now = System.currentTimeMillis();
    try {
      if (now - Files.getLastModifiedTime(checksum).toMillis() < Duration.ofDays(1).toMillis()) return;
      Download latest = latestYtDlpDownload();
      if (latest == null) return;
      if (latest.sha256().equals(cachedDigest)) {
        Files.setLastModifiedTime(checksum, FileTime.fromMillis(now));
      } else if (install(latest, Path.of(getYtDlpPath()), Tool.YT_DLP)) {
        storeSha256(checksum, latest.sha256());
        MediaFeature.info("Updated the managed yt-dlp binary");
      }
    } catch (IOException e) {
      MediaFeature.warn("Could not check the managed yt-dlp release: {}", e.getMessage());
    }
  }

  record Download(String url, String sha256) {
    boolean copyTo(InputStream source, OutputStream target) throws IOException {
      if (!url.endsWith(".zip")) return copyVerified(source, target, sha256);
      // Only the Deno releases are zipped. No archive-supplied path ever reaches the filesystem.
      try (var archive = new ZipInputStream(source)) {
        var entry = archive.getNextEntry();
        if (entry == null || !"deno".equals(entry.getName()) || entry.getSize() > MAX_BINARY_BYTES) {
          throw new IOException("unexpected Deno archive");
        }
        return copyVerified(archive, target, sha256) && archive.getNextEntry() == null;
      }
    }
  }

  record Platform(String ytDlpAsset, Download ffmpeg, Download deno) {}

  static Platform platform(String os, String arch) {
    if (!os.equalsIgnoreCase("linux")) return null;
    return switch (arch.toLowerCase(Locale.ROOT)) {
      case "amd64", "x86_64" -> new Platform("yt-dlp_linux", new Download(FFMPEG_URL_AMD64, FFMPEG_SHA256_AMD64),
        new Download(DENO_RELEASE + "deno-x86_64-unknown-linux-gnu.zip", DENO_SHA256_AMD64));
      case "aarch64", "arm64" -> new Platform("yt-dlp_linux_aarch64", new Download(FFMPEG_URL_ARM64, FFMPEG_SHA256_ARM64),
        new Download(DENO_RELEASE + "deno-aarch64-unknown-linux-gnu.zip", DENO_SHA256_ARM64));
      default -> null;
    };
  }

  private static Download latestYtDlpDownload() {
    String asset = PLATFORM.ytDlpAsset();
    try (HttpClient client = httpClient();
         InputStream input = fetch(client, YT_DLP_LATEST_RELEASE + YT_DLP_CHECKSUMS, Duration.ofSeconds(30))) {
      byte[] bytes = input.readNBytes(MAX_CHECKSUM_BYTES + 1);
      if (bytes.length > MAX_CHECKSUM_BYTES) throw new IOException("checksum file exceeds 64 KiB");
      String sha256 = publishedSha256(new String(bytes, StandardCharsets.UTF_8), asset);
      if (sha256 == null) throw new IOException("missing checksum for " + asset);
      return new Download(YT_DLP_LATEST_RELEASE + asset, sha256);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (IOException e) {
      MediaFeature.warn("Could not resolve latest yt-dlp release: {}", e.getMessage());
    }
    return null;
  }

  static String publishedSha256(String checksums, String assetName) {
    if (checksums == null || assetName == null) return null;
    for (String line : checksums.split("\\R")) {
      String trimmed = line.trim();
      if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
      String[] parts = trimmed.split("\\s+", 2);
      if (parts.length != 2) continue;
      String name = parts[1].startsWith("*") ? parts[1].substring(1) : parts[1];
      if (name.equals(assetName) && parts[0].matches("(?i)^[0-9a-f]{64}$")) {
        return parts[0].toLowerCase();
      }
    }
    return null;
  }

  private static String readStoredSha256(Path file) {
    try {
      String value = Files.readString(file, StandardCharsets.UTF_8).trim();
      return value.matches("(?i)^[0-9a-f]{64}$") ? value.toLowerCase() : null;
    } catch (IOException e) {
      return null;
    }
  }

  private static void storeSha256(Path file, String sha256) {
    try {
      Files.writeString(file, sha256 + System.lineSeparator(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      MediaFeature.warn("Could not store yt-dlp checksum: {}", e.getMessage());
    }
  }

  static final int SELF_EXTRACT_ATTEMPTS = 3;

  /** Only PyInstaller unpacking failures are transient. Provider errors must not multiply requests. */
  static boolean isSelfExtractionError(String output) {
    return output != null && output.contains("Failed to extract")
      && (output.contains("PYI-") || output.contains("_wrapper.abi3"));
  }

  static boolean supportedDeno(String output) {
    var version = DENO_VERSION.matcher(output);
    if (!version.find()) return false;
    int major = Integer.parseInt(version.group(1));
    return major > 2 || major == 2 && Integer.parseInt(version.group(2)) >= 3;
  }

  private boolean verify(String path, Tool tool) {
    try {
      checkVersion(path, tool, ytDlpTemp);
      return true;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (IOException e) {
      // Missing PATH candidates are routine on hosts that rely on automatic provisioning.
      if (path.equals(tool.command) && e.getMessage() != null && e.getMessage().contains("error=2,")) {
        MediaFeature.debug("{} is absent from PATH: {}", path, e.getMessage());
      } else {
        MediaFeature.warn("Could not verify {}: {}", path, e.getMessage());
      }
    }
    return false;
  }

  static void checkVersion(String path, Tool tool, Path ytDlpTemp) throws IOException, InterruptedException {
    for (int attempt = 1; attempt <= SELF_EXTRACT_ATTEMPTS; attempt++) {
      var result = MediaProcess.run(List.of(path, tool.versionFlag), 10, tool == Tool.YT_DLP ? ytDlpTemp : null);
      if (result.exitCode() == 0) {
        if (tool == Tool.DENO && !supportedDeno(new String(result.output(), StandardCharsets.UTF_8))) {
          throw new IOException("unsupported Deno version, expected 2.3 or later");
        }
        return;
      }
      if (!isSelfExtractionError(result.error()) || attempt == SELF_EXTRACT_ATTEMPTS) {
        // Only report bounded output from a version probe. Playback stderr can contain credentials.
        String detail = result.error().isBlank()
          ? new String(result.output(), StandardCharsets.UTF_8) : result.error();
        detail = detail.replaceAll("(?i)https?://\\S+", "[URL]").replaceAll("[\\p{Cntrl}]+", " ").strip();
        if (detail.length() > 512) detail = detail.substring(0, 512) + "...";
        throw new IOException(tool.command + " " + tool.versionFlag + " exited with code " + result.exitCode()
          + (tool == Tool.YT_DLP ? " (extraction directory " + ytDlpTemp + ")" : "")
          + (detail.isEmpty() ? "" : ": " + detail));
      }
      Thread.sleep(200L * attempt);
    }
  }

  private static InputStream fetch(HttpClient client, String url, Duration timeout)
      throws IOException, InterruptedException {
    var request = HttpRequest.newBuilder(URI.create(url)).timeout(timeout)
      .header("Accept", "application/octet-stream")
      .header("User-Agent", "CrabUtilities").build();
    var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
    if (response.statusCode() == 200) return response.body();
    response.body().close();
    throw new IOException("HTTP " + response.statusCode());
  }

  private boolean install(Download download, Path target, Tool tool) {
    try {
      installChecked(download, target, tool, ytDlpTemp);
      return true;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (IOException e) {
      MediaFeature.warn("Could not install {}: {}", target.getFileName(), e.getMessage());
    }
    return false;
  }

  /** Check the digest and run the staged binary before atomically replacing a working copy. */
  static void installChecked(Download download, Path target, Tool tool, Path ytDlpTemp)
      throws IOException, InterruptedException {
    Path tmp = null;
    try (HttpClient client = httpClient()) {
      Files.createDirectories(target.getParent());
      tmp = Files.createTempFile(target.getParent(), target.getFileName().toString(), ".tmp");
      try (var input = fetch(client, download.url(), Duration.ofMinutes(5));
           var file = Files.newOutputStream(tmp)) {
        if (!download.copyTo(input, file)) throw new IOException("SHA-256 mismatch");
      }
      if (!tmp.toFile().setExecutable(true)) throw new IOException("cannot make " + tmp + " executable");
      checkVersion(tmp.toString(), tool, ytDlpTemp);
      Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    } finally {
      if (tmp != null) try { Files.deleteIfExists(tmp); } catch (IOException ignored) {}
    }
  }

  private static HttpClient httpClient() {
    return HttpClient.newBuilder()
      .connectTimeout(Duration.ofSeconds(15))
      .followRedirects(HttpClient.Redirect.NORMAL)
      .build();
  }

  static boolean hasSha256(Path file, String expectedSha256) {
    try (InputStream in = Files.newInputStream(file)) {
      return copyVerified(in, OutputStream.nullOutputStream(), expectedSha256);
    } catch (IOException e) {
      return false;
    }
  }

  static boolean copyVerified(InputStream source, OutputStream target, String digest) throws IOException {
    try {
      var input = new DigestInputStream(source, MessageDigest.getInstance("SHA-256"));
      byte[] buffer = new byte[32 * 1024];
      long size = 0;
      int read;
      while ((read = input.read(buffer)) != -1) {
        size += read;
        if (size > MAX_BINARY_BYTES) throw new IOException("binary exceeds 256 MiB");
        target.write(buffer, 0, read);
      }
      return HexFormat.of().formatHex(input.getMessageDigest().digest()).equalsIgnoreCase(digest);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
