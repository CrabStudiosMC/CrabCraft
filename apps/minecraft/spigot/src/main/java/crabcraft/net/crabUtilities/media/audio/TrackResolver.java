package crabcraft.net.crabUtilities.media.audio;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import crabcraft.net.crabUtilities.media.MediaFeature;
import crabcraft.net.crabUtilities.media.file.MediaConfig;

import java.io.IOException;
import java.time.Clock;
import java.util.concurrent.TimeUnit;

public final class TrackResolver {
  static final class DrmException extends IOException {
    DrmException() { super("Track is DRM protected"); }
  }

  private final MediaConfig.Providers settings;
  private final TrackCache cache = new TrackCache(Clock.systemUTC());
  private final Cache<String, String> loggedFailures = CacheBuilder.newBuilder()
    .maximumSize(256).expireAfterWrite(30, TimeUnit.MINUTES).build();

  TrackResolver(MediaConfig.Providers settings) {
    this.settings = settings;
  }

  public record ResolvedTrack(String streamUrl, String title, Integer durationSeconds, Lavalink lavalink, String youtubeId) {
    ResolvedTrack(String source, String title, Integer durationSeconds) {
      this(source, title, durationSeconds, null, null);
    }
  }

  public ResolvedTrack resolve(String url) {
    return lookup(new TrackCache.Key(url), false).track();
  }

  TrackCache.Lookup lookup(TrackCache.Key key, boolean refresh) {
    return cache.lookup(key, refresh, () -> resolveUncached(key.source()));
  }

  void backoff(TrackCache.Key key, ResolvedTrack failed) {
    cache.backoff(key, failed);
  }

  private ResolvedTrack resolveUncached(String url) throws DrmException {
    try {
      var track = Lavalink.resolve(settings, url);
      loggedFailures.invalidate(url);
      return track;
    } catch (DrmException e) {
      throw e;
    } catch (IOException e) {
      String reason = e.getMessage() == null ? "media request failed" : e.getMessage();
      if (shouldLogFailure(url, reason)) MediaFeature.warn("Cannot resolve media: {}", reason);
      return null;
    }
  }

  boolean shouldLogFailure(String url, String failure) {
    return !failure.equals(loggedFailures.asMap().put(url, failure));
  }
}
