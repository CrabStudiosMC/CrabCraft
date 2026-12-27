package crabcraft.net.crabUtilities.media.source;

import crabcraft.net.crabUtilities.media.file.MediaConfig;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/** Creation and editing only. Configured filters can narrow the two providers. */
public enum MediaSourceKind {
  YOUTUBE("youtube"),
  SOUNDCLOUD("soundcloud");

  private final String permissionSuffix;

  MediaSourceKind(String permissionSuffix) {
    this.permissionSuffix = permissionSuffix;
  }

  public String permissionSuffix() {
    return permissionSuffix;
  }

  public static MediaSourceKind classify(String source, MediaConfig config) {
    if (source == null || source.isBlank()) return null;
    try {
      URI uri = new URI(source);
      if (uri.getHost() == null || uri.getUserInfo() != null
          || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) return null;
      var kind = switch (uri.getHost().toLowerCase(Locale.ROOT)) {
        case "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be" -> YOUTUBE;
        case "soundcloud.com", "www.soundcloud.com", "m.soundcloud.com", "on.soundcloud.com" -> SOUNDCLOUD;
        default -> null;
      };
      if (kind == null) return null;
      var rule = config.rules().get(kind);
      return rule != null && rule.filter().matcher(source).matches() ? kind : null;
    } catch (URISyntaxException ignored) {
      return null;
    }
  }
}
