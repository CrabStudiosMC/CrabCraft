package crabcraft.net.crabUtilities.media.audio;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import crabcraft.net.crabUtilities.media.MediaFeature;
import crabcraft.net.crabUtilities.media.file.MediaConfig;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

/** Resolves sources off the main thread. Each trust policy owns a separate cache. */
public final class TrackResolver {
  private static final Pattern RATE_LIMIT = Pattern.compile("(?i)http(?: error)? 429\\b|too many requests");
  private static final Pattern USER_AGENT = Pattern.compile("[ -~]{1,512}");
  private static final Pattern AUDIO_FILE = Pattern.compile("(?i).+\\.(?:aac|flac|m4a|mp3|oga|ogg|opus|wav)");
  private final BinaryProvisioner.Extractor ytDlp;
  private final MediaDestinationPolicy policy;
  private final MediaPolicyProxy proxy;
  private final MediaConfig.Providers settings;
  private final BiConsumer<String, String> failureLogger;
  private final TrackCache cache = new TrackCache(Clock.systemUTC());
  private final Cache<String, Boolean> rateLimited = CacheBuilder.newBuilder()
    .maximumSize(64).expireAfterWrite(1, TimeUnit.MINUTES).build();
  private final Cache<String, String> loggedFailures = CacheBuilder.newBuilder()
    .maximumSize(256).expireAfterWrite(30, TimeUnit.MINUTES).build();

  TrackResolver(BinaryProvisioner.Extractor ytDlp, MediaDestinationPolicy policy, MediaPolicyProxy proxy,
                MediaConfig.Providers settings) {
    this(ytDlp, policy, proxy, settings, (host, reason) -> MediaFeature.warn("Cannot resolve {}: {}", host, reason));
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

  public ResolvedTrack resolve(String url) {
    return lookup(url, false).track();
  }

  TrackCache.Key key(String url) {
    return new TrackCache.Key(url, effectiveCookies());
  }

  TrackCache.Lookup lookup(String url, boolean refresh) {
    var key = key(url);
    return lookup(key, url, refresh);
  }

  TrackCache.Lookup lookup(TrackCache.Key key, String url, boolean refresh) {
    return cache.lookup(key, refresh, () -> resolveUncached(url, key.cookies()));
  }

  void invalidate(TrackCache.Key key, ResolvedTrack failed) {
    cache.invalidate(key, failed);
  }

  void backoff(TrackCache.Key key, ResolvedTrack failed) {
    cache.backoff(key, failed);
  }

  private ResolvedTrack resolveUncached(String url, String cookies) {
    String host = "media source";
    try {
      URI source = policy.approve(url).uri();
      host = source.getHost();
      String path = source.getPath();
      // Public file links and operator-hosted audio do not need an extractor.
      if (AUDIO_FILE.matcher(path).matches()) {
        return new ResolvedTrack(url, path.substring(path.lastIndexOf('/') + 1), null);
      }
      String provider = providerHost(host);
      if (rateLimited.getIfPresent(provider) != null) return null;
      if (ytDlp == null) throw new IOException("yt-dlp is unavailable");
      List<String> command = command(ytDlp.path(), cookies, proxy.url(), url, ytDlp.runtime(settings.jsRuntime()));
      for (int attempt = 1; ; attempt++) {
        MediaProcess.Result result = MediaProcess.run(command, 30, ytDlp.tempDirectory());
        if (result.exitCode() == 0) {
          if (result.output().length > MediaProcess.MAX_OUTPUT_BYTES) {
            throw new IOException("oversized metadata");
          }
          ResolvedTrack track = parseOutput(new String(result.output(), StandardCharsets.UTF_8));
          policy.approve(track.streamUrl());
          loggedFailures.invalidate(url);
          return track;
        }
        if (RATE_LIMIT.matcher(result.error()).find()) {
          rateLimited.put(provider, true);
          throw new IOException("provider rate limit. Pausing new lookups for one minute");
        }
        if (attempt >= BinaryProvisioner.SELF_EXTRACT_ATTEMPTS
            || !BinaryProvisioner.isSelfExtractionError(result.error())) {
          throw new IOException(failureMessage(result));
        }
        Thread.sleep(200L * attempt);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (IOException e) {
      String reason = e.getMessage() == null ? "media request failed" : e.getMessage();
      if (shouldLogFailure(url, reason)) failureLogger.accept(host, reason);
    }
    return null;
  }

  static String providerHost(String host) {
    String name = host.toLowerCase(Locale.ROOT);
    return name.equals("youtu.be") || name.endsWith(".youtube.com") ? "youtube.com" : name;
  }

  // Provider errors can contain signed URLs and private account details.
  static String failureMessage(MediaProcess.Result result) {
    String error = result.error().toLowerCase(Locale.ROOT);
    if (error.contains("[pyi-") || error.contains("failed to map segment from shared object")
        || BinaryProvisioner.isSelfExtractionError(result.error())) {
      return "yt-dlp failed to start (exit " + result.exitCode()
        + "). Check free space and write/execute permissions in media/yt-dlp-tmp";
    }
    if (error.contains("sign in") || error.contains("403") || error.contains("private video")) {
      return "provider denied access. Use an authorised, accessible source";
    }
    if (error.contains("javascript") || error.contains("js runtime") || error.contains("challenge")) {
      return "check yt-dlp, its EJS package and the JavaScript runtime";
    }
    if (error.contains("timed out")) return "provider timed out";
    if (error.contains("no such option")) return "unsupported option. Check the yt-dlp version";
    return "yt-dlp exited with code " + result.exitCode();
  }

  static List<String> command(String ytDlp, String cookies, String policyProxyUrl, String url,
                              String jsRuntime) {
    List<String> command = new ArrayList<>(List.of(
      ytDlp, "--ignore-config", "-f", "bestaudio[protocol=https]/bestaudio/best",
      "--no-playlist", "--playlist-end", "1", "--no-warnings", "--no-cache-dir",
      "--socket-timeout", "15", "--proxy", policyProxyUrl));
    if (!jsRuntime.isBlank()) {
      // yt-dlp otherwise prefers its implicit Deno on PATH even when the operator chose Node.
      command.add("--no-js-runtimes");
      command.add("--js-runtimes");
      command.add(jsRuntime);
    }
    if (!cookies.isBlank()) {
      command.add("--cookies");
      command.add(cookies);
    }
    command.add("--print");
    command.add("%(.{title,url,duration,is_live,live_status,acodec,http_headers})j");
    command.add("--");
    command.add(url);
    return command;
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
