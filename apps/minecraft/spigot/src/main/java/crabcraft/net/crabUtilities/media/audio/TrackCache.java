package crabcraft.net.crabUtilities.media.audio;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import crabcraft.net.crabUtilities.media.audio.TrackResolver.ResolvedTrack;
import crabcraft.net.crabUtilities.media.source.MediaSourceKind;

import java.net.URI;
import java.time.Clock;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Concurrent requests for the same track share one Lavalink lookup. */
final class TrackCache {
  private static final Pattern YOUTUBE_LINK = Pattern.compile(
    "https?://(?:(?:(?:www|music|m)\\.)?youtube\\.com/(?:watch\\?v=|shorts/|live/)|youtu\\.be/)"
      + "([\\w-]{11})(?:[?&](?:si|feature)=[\\w-]+)*");
  private static final long RETRY_MILLIS = TimeUnit.SECONDS.toMillis(30);

  private final Cache<Key, Entry> entries = CacheBuilder.newBuilder()
    .maximumSize(256).expireAfterWrite(10, TimeUnit.MINUTES).build();
  private final Clock clock;

  TrackCache(Clock clock) {
    this.clock = clock;
  }

  record Key(String source) {
    Key {
      // Only discard sharing tags. Preserve timestamps, playlists and custom URL parameters.
      var match = YOUTUBE_LINK.matcher(source);
      if (match.matches()) source = "https://www.youtube.com/watch?v=" + match.group(1);
      if (MediaSourceKind.forUrl(source) == MediaSourceKind.SPOTIFY) {
        // Spotify appends sharing and playlist context to the same track.
        String[] path = URI.create(source).getRawPath().split("/");
        source = "https://open.spotify.com/track/" + path[path.length - 1];
      }
    }
  }

  // Keep identity equality for conditional remove/replace, even if the next URL is identical.
  private static final class Entry {
    final ResolvedTrack track;
    final long expiresAt;
    final boolean drmProtected;

    Entry(ResolvedTrack track, long expiresAt, boolean drmProtected) {
      this.track = track;
      this.expiresAt = expiresAt;
      this.drmProtected = drmProtected;
    }
  }

  record Lookup(ResolvedTrack track, boolean cached, boolean drmProtected) {}

  interface Loader {
    ResolvedTrack get() throws TrackResolver.DrmException;
  }

  Lookup lookup(Key key, boolean refresh, Loader load) {
    Entry previous = entries.getIfPresent(key);
    if (previous != null) {
      if (clock.millis() < previous.expiresAt && (!refresh || previous.track == null)) {
        return new Lookup(previous.track, true, previous.drmProtected);
      }
      entries.asMap().remove(key, previous);
    }
    try {
      Entry entry = entries.get(key, () -> {
        try {
          ResolvedTrack track = load.get();
          return new Entry(track, track == null ? clock.millis() + RETRY_MILLIS : Long.MAX_VALUE, false);
        } catch (TrackResolver.DrmException e) {
          return new Entry(null, clock.millis() + RETRY_MILLIS, true);
        }
      });
      return new Lookup(entry.track, false, entry.drmProtected);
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
      entries.asMap().replace(key, entry, new Entry(null, clock.millis() + RETRY_MILLIS, false));
    }
  }
}
