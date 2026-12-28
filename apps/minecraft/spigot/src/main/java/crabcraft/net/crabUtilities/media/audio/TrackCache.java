package crabcraft.net.crabUtilities.media.audio;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import crabcraft.net.crabUtilities.media.audio.TrackResolver.ResolvedTrack;

import java.time.Clock;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** A bounded cache per destination policy. Concurrent misses share one extraction. */
final class TrackCache {
  private static final Pattern YOUTUBE_LINK = Pattern.compile(
    "https?://(?:(?:(?:www|music|m)\\.)?youtube\\.com/(?:watch\\?v=|shorts/|live/)|youtu\\.be/)"
      + "([\\w-]{11})(?:[?&](?:si|feature)=[\\w-]+)*");
  private static final Pattern EXPIRY = Pattern.compile("[?&]expire=(\\d{10})(?:&|$)");
  private static final long RETRY_MILLIS = TimeUnit.SECONDS.toMillis(30);

  private final Cache<Key, Entry> entries = CacheBuilder.newBuilder()
    .maximumSize(256).expireAfterWrite(10, TimeUnit.MINUTES).build();
  private final Clock clock;

  TrackCache(Clock clock) {
    this.clock = clock;
  }

  record Key(String source, String cookies) {
    Key {
      // Only discard sharing tags. Preserve timestamps, playlists and custom URL parameters.
      var match = YOUTUBE_LINK.matcher(source);
      if (match.matches()) source = "https://www.youtube.com/watch?v=" + match.group(1);
    }
  }

  // Keep identity equality for conditional remove/replace, even if the next URL is identical.
  private static final class Entry {
    final ResolvedTrack track;
    final long expiresAt;

    Entry(ResolvedTrack track, long expiresAt) {
      this.track = track;
      this.expiresAt = expiresAt;
    }
  }

  record Lookup(ResolvedTrack track, boolean cached) {}

  Lookup lookup(Key key, boolean refresh, Supplier<ResolvedTrack> load) {
    Entry previous = entries.getIfPresent(key);
    if (previous != null) {
      if (clock.millis() < previous.expiresAt && (!refresh || previous.track == null)) {
        return new Lookup(previous.track, true);
      }
      entries.asMap().remove(key, previous);
    }
    try {
      Entry entry = entries.get(key, () -> {
        ResolvedTrack track = load.get();
        return new Entry(track, track == null ? clock.millis() + RETRY_MILLIS : expiresAt(track));
      });
      return new Lookup(entry.track, false);
    } catch (ExecutionException e) {
      throw new IllegalStateException(e.getCause());
    }
  }

  /** An old decoder must never invalidate a newer resolution for the same source. */
  void invalidate(Key key, ResolvedTrack failed) {
    Entry entry = entries.getIfPresent(key);
    if (entry != null && entry.track == failed) entries.asMap().remove(key, entry);
  }

  void backoff(Key key, ResolvedTrack failed) {
    Entry entry = entries.getIfPresent(key);
    if (entry != null && entry.track == failed) {
      entries.asMap().replace(key, entry, new Entry(null, clock.millis() + RETRY_MILLIS));
    }
  }

  private static long expiresAt(ResolvedTrack track) {
    var expiry = EXPIRY.matcher(track.streamUrl());
    return expiry.find() ? Long.parseLong(expiry.group(1)) * 1000L - 60_000L : Long.MAX_VALUE;
  }
}
