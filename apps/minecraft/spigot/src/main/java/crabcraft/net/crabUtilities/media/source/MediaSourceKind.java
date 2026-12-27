package crabcraft.net.crabUtilities.media.source;

import crabcraft.net.crabUtilities.media.file.MediaConfig;

/** Order matters. The generic HTTP permission is the last resort. */
public enum MediaSourceKind {
  YOUTUBE("youtube"),
  SOUNDCLOUD("soundcloud"),
  HTTP("http");

  private final String permissionSuffix;

  MediaSourceKind(String permissionSuffix) {
    this.permissionSuffix = permissionSuffix;
  }

  public String permissionSuffix() {
    return permissionSuffix;
  }

  public static MediaSourceKind classify(String source, MediaConfig config) {
    if (source == null || source.isBlank()) return null;
    for (MediaSourceKind kind : values()) {
      var rule = config.rules().get(kind);
      if (rule != null && rule.filter().matcher(source).matches()) return kind;
    }
    return null;
  }
}
