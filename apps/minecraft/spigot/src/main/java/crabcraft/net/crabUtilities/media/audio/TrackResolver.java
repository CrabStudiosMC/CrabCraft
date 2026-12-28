package crabcraft.net.crabUtilities.media.audio;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import crabcraft.net.crabUtilities.media.MediaFeature;
import crabcraft.net.crabUtilities.media.file.MediaConfig;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

/** Resolves sources off the main thread. Failures and provider cooldowns stay within each trust policy. */
public final class TrackResolver {
  private static final String INFO = "CRAB_TRACK=";
  private static final Pattern FORBIDDEN = Pattern.compile("(?i)http(?: error)? 403\\b|\\b403 forbidden\\b");
  private static final Pattern RATE_LIMIT = Pattern.compile("(?i)http(?: error)? 429\\b|too many requests");
  private static final Pattern USER_AGENT = Pattern.compile("[ -~]{1,512}");
  private static final Pattern AUDIO_FILE = Pattern.compile("(?i).+\\.(?:aac|flac|m4a|mp3|oga|ogg|opus|wav)");
  private final BinaryProvisioner.Extractor ytDlp;
  private final MediaDestinationPolicy policy;
  private final MediaPolicyProxy proxy;
  private final MediaConfig.Providers settings;
  private final BiConsumer<String, String> failureLogger;
  private final Cache<String, Boolean> failed = CacheBuilder.newBuilder()
    .maximumSize(256).expireAfterWrite(30, TimeUnit.SECONDS).build();
  private final Cache<String, Boolean> rateLimited = CacheBuilder.newBuilder()
    .maximumSize(64).expireAfterWrite(1, TimeUnit.MINUTES).build();
  private final Cache<String, String> loggedFailures = CacheBuilder.newBuilder()
    .maximumSize(256).expireAfterWrite(30, TimeUnit.MINUTES).build();

  TrackResolver(BinaryProvisioner.Extractor ytDlp, MediaDestinationPolicy policy, MediaPolicyProxy proxy,
                MediaConfig.Providers settings) {
    this(ytDlp, policy, proxy, settings, (host, reason) -> MediaFeature.warn("Media request failed for {}: {}", host, reason));
  }

  TrackResolver(BinaryProvisioner.Extractor ytDlp, MediaDestinationPolicy policy, MediaPolicyProxy proxy,
                MediaConfig.Providers settings, BiConsumer<String, String> failureLogger) {
    this.failureLogger = failureLogger;
    this.ytDlp = ytDlp;
    this.policy = policy;
    this.proxy = proxy;
    this.settings = settings;
  }

  /** Duration is unknown for live streams and direct audio files. */
  public record ResolvedTrack(String streamUrl, String title, Integer durationSeconds, String userAgent,
                              String audioCodec) {
    public ResolvedTrack(String streamUrl, String title, Integer durationSeconds, String userAgent) {
      this(streamUrl, title, durationSeconds, userAgent, "");
    }

    ResolvedTrack(String streamUrl, String title, Integer durationSeconds) {
      this(streamUrl, title, durationSeconds, null);
    }
  }

  DiscAudioCache.Key key(String url) {
    return new DiscAudioCache.Key(url, effectiveCookies());
  }

  // The stream owns the downloader until it hands it to FFmpeg. Direct files need no downloader.
  record Input(ResolvedTrack track, Process downloader) implements AutoCloseable {
    @Override public void close() { MediaProcess.stop(downloader); }
  }

  ResolvedTrack resolve(String url) throws InterruptedException {
    var input = open(url, false, () -> false);
    return input == null ? null : input.track();
  }

  boolean recentlyFailed(String url) {
    return failed.getIfPresent(url) != null;
  }

  Input open(String url, boolean stream, BooleanSupplier cancelled) throws InterruptedException {
    String host = "media source";
    if (cancelled.getAsBoolean() || recentlyFailed(url)) return null;
    try {
      URI source = policy.approve(url).uri();
      host = source.getHost();
      String path = source.getPath();
      if (AUDIO_FILE.matcher(path).matches()) {
        return new Input(new ResolvedTrack(url, path.substring(path.lastIndexOf('/') + 1), null), null);
      }
      if (rateLimited.getIfPresent(providerHost(host)) != null) return null;
      if (ytDlp == null) throw new IOException("yt-dlp is unavailable");
      var args = command(ytDlp.path(), effectiveCookies(), proxy.url(), url, stream);
      if (stream) {
        // Only the policy proxy may access the network. Disable yt-dlp's external FFmpeg fallback.
        args.addAll(1, List.of("--ffmpeg-location", ytDlp.tempDirectory().toAbsolutePath().toString()));
      }
      return extract(args, url, host, stream, cancelled);
    } catch (IOException e) {
      if (!cancelled.getAsBoolean()) report(url, host, e.getMessage());
      return null;
    }
  }

  private Input extract(List<String> args, String url, String host, boolean stream, BooleanSupplier cancelled)
      throws IOException, InterruptedException {
    Process process = MediaProcess.start(args, ytDlp.tempDirectory());
    boolean keep = false;
    try {
      // With -o -, yt-dlp dedicates stdout to audio and writes --print to stderr.
      var metadata = new CompletableFuture<ResolvedTrack>();
      Thread.ofVirtual().name("CD-track-info").start(() -> readInfo(process, metadata, url, host, cancelled));
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
      while ((!metadata.isDone() || (!stream && process.isAlive())) && !cancelled.getAsBoolean()) {
        if (System.nanoTime() >= deadline) throw new IOException("yt-dlp timed out");
        Thread.sleep(50);
      }
      if (cancelled.getAsBoolean()) return null;
      var track = metadata.join();
      if (track == null || (!stream && process.exitValue() != 0)) return null;
      policy.approve(track.streamUrl());
      keep = stream;
      return new Input(track, stream ? process : null);
    } finally {
      if (!keep) MediaProcess.stop(process);
    }
  }

  private void readInfo(Process process, CompletableFuture<ResolvedTrack> metadata,
                        String url, String host, BooleanSupplier cancelled) {
    try (var in = new BufferedInputStream(process.getErrorStream())) {
      var line = new ByteArrayOutputStream();
      for (;;) {
        int c = in.read();
        if (c == -1 || c == 10) {
          String value = line.toString(StandardCharsets.UTF_8).strip();
          line.reset();
          if (!metadata.isDone() && value.startsWith(INFO)) {
            metadata.complete(parseOutput(value.substring(INFO.length())));
          } else if (!cancelled.getAsBoolean()) {
            // Closing the decoder at the horn limit or ejecting a disc can break the pipe.
            boolean limited = RATE_LIMIT.matcher(value).find();
            if (limited) rateLimited.put(providerHost(host), true);
            if (limited || value.contains("[PYI-") || (value.startsWith("ERROR:") && !value.contains("Broken pipe"))) {
              report(url, host, failureMessage(value, metadata.isDone()));
            }
          }
          if (c == -1) break;
        } else if (line.size() < MediaProcess.MAX_OUTPUT_BYTES) line.write(c);
      }
    } catch (IOException ignored) {
      // Ejection closes the pipe. Never log raw stderr or signed media URLs.
    } finally {
      metadata.complete(null);
    }
  }

  private void report(String url, String host, String reason) {
    failed.put(url, true);
    if (shouldLogFailure(url, reason)) failureLogger.accept(host, reason);
  }

  static String providerHost(String host) {
    String name = host.toLowerCase(Locale.ROOT);
    return name.equals("youtu.be") || name.endsWith(".youtube.com") ? "youtube.com" : name;
  }

  // Provider errors can contain signed URLs and private account details.
  static String failureMessage(String message, boolean hasMetadata) {
    String error = message.toLowerCase(Locale.ROOT);
    if (error.contains("[pyi-") || error.contains("failed to map segment from shared object")
        || BinaryProvisioner.isSelfExtractionError(message)) {
      return "yt-dlp failed to start. Check free space and permissions in media/yt-dlp-tmp";
    }
    if (RATE_LIMIT.matcher(error).find()) return "provider rate limit, pausing requests for one minute";
    if (FORBIDDEN.matcher(error).find()) {
      if (error.contains("tunnel connection failed")) return "proxy refused the connection (HTTP 403)";
      return hasMetadata ? "audio request refused after metadata lookup (HTTP 403)"
        : "metadata request refused (HTTP 403)";
    }
    if (error.contains("private video")) return "private video";
    if (error.contains("sign in")) return "provider requires sign-in";
    if (error.contains("requested format is not available")) return "no playable format available";
    if (error.contains("javascript") || error.contains("js runtime") || error.contains("challenge")) {
      return "source requires a JavaScript runtime, which is disabled";
    }
    if (error.contains("timed out")) return "provider timed out";
    if (error.contains("no such option")) return "unsupported option. Check the yt-dlp version";
    return "yt-dlp could not retrieve this source";
  }

  static List<String> command(String ytDlp, String cookies, String policyProxyUrl, String url, boolean stream) {
    List<String> args = new ArrayList<>(List.of(ytDlp, "--ignore-config", "--no-plugin-dirs",
      "--no-js-runtimes", "--no-remote-components", "--no-playlist", "--playlist-end", "1",
      "--no-warnings", "--no-cache-dir", "--socket-timeout", "15", "--proxy", policyProxyUrl,
      "-f", "bestaudio[protocol=https]/bestaudio/best", "--quiet", "--no-progress",
      "--print", (stream ? "before_dl:" : "") + INFO + "%(.{title,url,duration,is_live,live_status,acodec,http_headers})j",
      "-o", "-"));
    if (stream) args.addAll(List.of("--no-simulate", "--downloader", "native", "--fixup", "never",
      "--no-part", "--retries", "0", "--fragment-retries", "0", "--abort-on-unavailable-fragments"));
    else args.add("--simulate");
    if (!cookies.isBlank()) args.addAll(List.of("--cookies", cookies));
    args.addAll(List.of("--", url));
    return args;
  }

  boolean shouldLogFailure(String url, String failure) {
    return !failure.equals(loggedFailures.asMap().put(url, failure));
  }

  static ResolvedTrack parseOutput(String output) throws IOException {
    try {
      JsonElement parsed = JsonParser.parseString(output.trim());
      if (!parsed.isJsonObject()) throw new IOException("yt-dlp metadata is not a JSON object");
      JsonObject object = parsed.getAsJsonObject();
      String streamUrl = requiredString(object, "url");
      String title = object.has("title") && !object.get("title").isJsonNull()
        ? object.get("title").getAsString() : "Unknown";
      Integer duration = null;
      // A live stream can report the elapsed time as its duration.
      boolean live = object.has("is_live") && !object.get("is_live").isJsonNull() && object.get("is_live").getAsBoolean();
      if (object.has("live_status") && !object.get("live_status").isJsonNull()) {
        String status = object.get("live_status").getAsString();
        live |= status.equals("is_live") || status.equals("is_upcoming") || status.equals("post_live");
      }
      if (!live && object.has("duration") && !object.get("duration").isJsonNull()) {
        double raw = object.get("duration").getAsDouble();
        if (Double.isFinite(raw) && raw >= 0 && raw <= Integer.MAX_VALUE) {
          duration = (int) Math.floor(raw);
        }
      }
      // Some signed streams require the extractor's user agent. Never forward cookies or arbitrary headers.
      JsonElement headers = object.get("http_headers");
      JsonElement agent = headers instanceof JsonObject values ? values.get("User-Agent") : null;
      String userAgent = agent != null && agent.isJsonPrimitive() && USER_AGENT.matcher(agent.getAsString()).matches()
        ? agent.getAsString() : null;
      JsonElement codec = object.get("acodec");
      return new ResolvedTrack(streamUrl, title, duration, userAgent,
        codec != null && codec.isJsonPrimitive() ? codec.getAsString().toLowerCase(Locale.ROOT) : "");
    } catch (IOException e) {
      throw e;
    } catch (RuntimeException e) {
      throw new IOException("yt-dlp returned invalid structured metadata", e);
    }
  }

  private static String requiredString(JsonObject object, String field) throws IOException {
    if (!object.has(field) || object.get(field).isJsonNull()
        || !object.get(field).isJsonPrimitive()
        || !object.get(field).getAsJsonPrimitive().isString()) {
      throw new IOException("yt-dlp metadata is missing " + field);
    }
    String value = object.get(field).getAsString();
    if (value.isBlank()) throw new IOException("yt-dlp metadata contains a blank " + field);
    return value;
  }

  private String effectiveCookies() {
    String cookies = settings.cookies();
    if (cookies == null || cookies.isBlank()) return "";
    File cookieFile = new File(cookies);
    return cookieFile.isFile() ? cookieFile.getAbsolutePath() : "";
  }
}
