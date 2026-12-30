package crabcraft.net.crabUtilities.media.audio;

import crabcraft.net.crabUtilities.media.MediaFeature;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/** Find operator-managed media tools first, then install verified binaries in the plugin directory. */
public final class BinaryProvisioner {
  private static final long MAX_BINARY_BYTES = 256L * 1024 * 1024;
  private static final String FFMPEG_URL_AMD64 =
    "https://github.com/eugeneware/ffmpeg-static/releases/download/b6.1.1/ffmpeg-linux-x64";
  private static final String FFMPEG_SHA256_AMD64 =
    "e7e7fb30477f717e6f55f9180a70386c62677ef8a4d4d1a5d948f4098aa3eb99";
  private static final String FFMPEG_URL_ARM64 =
    "https://github.com/eugeneware/ffmpeg-static/releases/download/b6.1.1/ffmpeg-linux-arm64";
  private static final String FFMPEG_SHA256_ARM64 =
    "6bb182d0d75d23028db82e9e4f723ca69b853d055698486e6984ddb2c06fb8ce";

  record Download(String url, String sha256) {}
  private final String ffmpegPath;

  public BinaryProvisioner() {
    var feature = MediaFeature.get();
    var path = feature.getDataFolder().toPath().resolve("bin/ffmpeg").toAbsolutePath();
    ffmpegPath = resolve(feature.getMediaConfig().providers().ffmpegPath(), path);
    if (ffmpegPath == null) MediaFeature.error("Check media.providers.ffmpeg-path in modules/media.yml");
  }

  public String getFfmpegPath() { return ffmpegPath; }

  static Download platform(String os, String arch) {
    if (!os.equalsIgnoreCase("linux")) return null;
    return switch (arch.toLowerCase(Locale.ROOT)) {
      case "amd64", "x86_64" -> new Download(FFMPEG_URL_AMD64, FFMPEG_SHA256_AMD64);
      case "aarch64", "arm64" -> new Download(FFMPEG_URL_ARM64, FFMPEG_SHA256_ARM64);
      default -> null;
    };
  }

  private static String resolve(String setting, Path path) {
    boolean auto = "auto".equalsIgnoreCase(setting);
    String command = auto || setting.isBlank() ? "ffmpeg" : setting;
    try {
      if (works(command)) return command;
      Download download = platform(System.getProperty("os.name"), System.getProperty("os.arch"));
      if (!auto || download == null) return null;
      if (!hasSha256(path, download.sha256()) || !works(path.toString())) installChecked(download, path);
      return path.toString();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (IOException e) {
      MediaFeature.warn("Could not install FFmpeg: {}", e.getMessage());
    }
    return null;
  }

  private static boolean works(String path) throws InterruptedException {
    try {
      return MediaProcess.run(List.of(path, "-version"), 10).exitCode() == 0;
    } catch (IOException e) {
      return false;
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

  /** Check the digest and run the staged binary before atomically replacing a working copy. */
  static void installChecked(Download download, Path target)
      throws IOException, InterruptedException {
    Path tmp = null;
    try (HttpClient client = httpClient()) {
      Files.createDirectories(target.getParent());
      tmp = Files.createTempFile(target.getParent(), target.getFileName().toString(), ".tmp");
      try (var input = fetch(client, download.url(), Duration.ofMinutes(5));
           var file = Files.newOutputStream(tmp)) {
        if (!copyVerified(input, file, download.sha256())) throw new IOException("SHA-256 mismatch");
      }
      if (!tmp.toFile().setExecutable(true)) throw new IOException("cannot make " + tmp + " executable");
      if (!works(tmp.toString())) throw new IOException("FFmpeg failed its version check");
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
