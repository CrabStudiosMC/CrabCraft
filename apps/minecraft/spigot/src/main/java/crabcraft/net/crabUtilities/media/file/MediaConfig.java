package crabcraft.net.crabUtilities.media.file;

import crabcraft.net.crabUtilities.media.source.MediaSourceKind;
import org.bukkit.configuration.ConfigurationSection;

import java.util.EnumMap;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Immutable snapshot. Audio workers never read Bukkit's mutable configuration. */
public record MediaConfig(boolean debug, Disc discs, Horn horns, Providers providers,
                          Map<MediaSourceKind, Rule> rules) {
  public record Disc(float volume, boolean allowHoppers, int min, int max, int defaultRange,
                     DiscCache cache) {}
  public record DiscCache(boolean enabled, long maxBytes, int expireDays, int maxSeconds) {}
  public record Horn(float volume, int range, int maxSeconds, int cooldownTicks, int cacheSize) {}
  public record Providers(String ffmpegPath, String lavalinkUrl, String lavalinkPassword) {}
  public MediaSourceKind classify(String source) {
    var kind = MediaSourceKind.forUrl(source);
    var rule = kind == null ? null : rules.get(kind);
    return rule != null && rule.filter().matcher(source).matches() ? kind : null;
  }

  public record Rule(Pattern filter, int model) {}

  public static MediaConfig load(ConfigurationSection config) {
    var rules = new EnumMap<MediaSourceKind, Rule>(MediaSourceKind.class);
    for (MediaSourceKind kind : MediaSourceKind.values()) {
      String path = "media.creation.remote." + kind.permissionSuffix();
      String filter = config.getString(path + ".filter", "");
      try {
        rules.put(kind, new Rule(Pattern.compile(filter), config.getInt(path + ".custom-model")));
      } catch (PatternSyntaxException ignored) {
        // A broken filter cannot authorise its provider.
      }
    }

    int min = Math.max(0, config.getInt("media.discs.range.min", 4));
    int max = Math.max(min, config.getInt("media.discs.range.max", 32));
    return new MediaConfig(
      config.getBoolean("media.debug"),
      new Disc((float) config.getDouble("media.discs.volume", 1),
        config.getBoolean("media.discs.allow-hoppers", true), min, max,
        Math.clamp(config.getInt("media.discs.range.default", 24), min, max),
        new DiscCache(config.getBoolean("media.discs.cache.enabled", true),
          Math.clamp(config.getLong("media.discs.cache.max-size-mb", 2048), 0, 1_048_576) * 1024L * 1024L,
          Math.clamp(config.getInt("media.discs.cache.expire-after-days", 14), 1, 3650),
          Math.clamp(config.getInt("media.discs.cache.max-track-duration-minutes", 15), 1, 1440) * 60)),
      new Horn((float) config.getDouble("media.horns.volume", 1),
        Math.max(1, config.getInt("media.horns.range", 128)),
        Math.max(1, config.getInt("media.horns.max-length-seconds", 7)),
        Math.max(0, config.getInt("media.horns.cooldown-ticks", 140)),
        config.getBoolean("media.horns.cache.enabled", true)
          ? Math.max(0, config.getInt("media.horns.cache.size", 50)) : 0),
      new Providers(config.getString("media.providers.ffmpeg-path", "auto"),
        config.getString("media.providers.lavalink.url", "").strip(),
        config.getString("media.providers.lavalink.password", "")),
      Map.copyOf(rules));
  }
}
