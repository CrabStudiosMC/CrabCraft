package crabcraft.net.crabUtilities.media.source;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Pattern;

/** Classifies links without resolving hostnames. */
public enum MediaSourceKind {
  YOUTUBE, SOUNDCLOUD, SPOTIFY;

  private static final Pattern SPOTIFY_TRACK = Pattern.compile(
    "/(?:intl-[a-zA-Z]{2}/)?track/[a-zA-Z0-9]{22}/?");

  public String permissionSuffix() {
    return name().toLowerCase(Locale.ROOT);
  }

  public static MediaSourceKind forUrl(String url) {
    if (url == null || url.length() > 4096) return null;
    try {
      URI uri = URI.create(url);
      if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getPort() != -1
          || !uri.getRawAuthority().equalsIgnoreCase(uri.getHost())
          || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
          || uri.getRawPath().length() < 2 || uri.getRawPath().startsWith("//")) return null;
      String host = uri.getHost().toLowerCase(Locale.ROOT);
      return switch (host) {
        case "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be" -> YOUTUBE;
        case "soundcloud.com", "www.soundcloud.com", "m.soundcloud.com", "on.soundcloud.com" -> SOUNDCLOUD;
        case "open.spotify.com" -> SPOTIFY_TRACK.matcher(uri.getRawPath()).matches() ? SPOTIFY : null;
        default -> null;
      };
    } catch (IllegalArgumentException ignored) {
      return null;
    }
  }
}
