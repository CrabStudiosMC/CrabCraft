package crabcraft.net.crabUtilities.media.util;

import crabcraft.net.crabUtilities.CrabUtilities;
import crabcraft.net.crabUtilities.media.MediaFeature;
import crabcraft.net.crabUtilities.media.audio.AudioCapacityRegressionAssertions;
import crabcraft.net.crabUtilities.media.file.MediaConfig;
import crabcraft.net.crabUtilities.media.source.MediaSourceKind;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;

public final class MediaFeatureSecurityRegressionTest {
  public static void main(String[] args) throws Exception {
    verifyProviderMatchesWholeUrl();
    verifyPermissionDefaults();
    verifyMessagesAreNotConfigurable();
    verifyEnableOwnsInitialisation();
    verifySinkTimeAuthorisation();
    verifyNumericBounds();
    AudioCapacityRegressionAssertions.verify();
  }

  private static void verifyProviderMatchesWholeUrl() throws Exception {
    YamlConfiguration yaml = loadMedia();
    MediaConfig config = MediaConfig.load(yaml);
    check(config.classify("https://www.youtube.com/watch?v=abc") == MediaSourceKind.YOUTUBE,
      "valid YouTube URLs must remain publicly classifiable");
    check(config.classify("https://youtu.be/abc") == MediaSourceKind.YOUTUBE,
      "short YouTube links must remain publicly classifiable");
    check(config.classify("https://soundcloud.com/artist/track") == MediaSourceKind.SOUNDCLOUD,
      "valid SoundCloud URLs must remain publicly classifiable");
    check(config.classify("https://on.soundcloud.com/shared") == MediaSourceKind.SOUNDCLOUD,
      "SoundCloud share links were rejected");
    check(config.classify("https://music.youtube.com/watch?v=abc") == MediaSourceKind.YOUTUBE,
      "YouTube Music links were rejected");
    check(config.discs().cache().equals(new MediaConfig.DiscCache(true, 2048L * 1024 * 1024, 14, 900)),
      "unexpected disc cache defaults");
    String channel = "test-" + java.util.UUID.randomUUID();
    String id = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 22);
    check(config.classify("https://open.spotify.com/track/" + id) == MediaSourceKind.SPOTIFY,
      "Spotify track rejected");
    check(config.classify("https://open.spotify.com/intl-gb/track/" + id + "?si=" + channel)
      == MediaSourceKind.SPOTIFY, "regional Spotify share rejected");
    yaml.set("media.creation.remote.spotify.filter", ".+");
    yaml.set("media.creation.remote.twitch.filter", ".+");
    yaml.set("media.creation.remote.bandcamp.filter", ".+");
    yaml.set("media.creation.remote.http.filter", ".+");
    yaml.set("media.creation.remote.youtube.filter", ".+");
    var legacy = MediaConfig.load(yaml);
    for (String other : Set.of("https://example.org/track.mp3", "https://www.twitch.tv.invalid/test",
        "https://open.spotify.com/playlist/" + id, "https://open.spotify.com/album/" + id,
        "https://open.spotify.com.invalid/track/" + id, "https://open.spotify.com/track/" + id + "/extra",
        "https://www.twitch.tv/" + channel, "https://" + channel + ".bandcamp.com/track/" + channel,
        "http://127.0.0.1/?next=https://www.youtube.com/watch?v=abc",
        "http://169.254.169.254/https://soundcloud.com/artist/track", "https://youtube.com.example.org/watch?v=abc")) {
      check(legacy.classify(other) == null, "old filters allowed another provider");
    }
    yaml.set("media.creation.remote.youtube.filter", "[");
    yaml.set("media.horns.cache.enabled", false);
    yaml.set("media.discs.cache.enabled", false);
    yaml.set("media.discs.cache.max-size-mb", 64);
    yaml.set("media.discs.cache.expire-after-days", 3);
    yaml.set("media.discs.cache.max-track-duration-minutes", 5);
    MediaConfig reloaded = MediaConfig.load(yaml);
    check(reloaded.classify("https://youtu.be/abc") == null,
      "invalid provider regex granted public creation");
    check(reloaded.discs().cache().equals(new MediaConfig.DiscCache(false, 64L * 1024 * 1024, 3, 300)),
      "disc cache settings did not reload");
    check(reloaded.horns().cacheSize() == 0 && config.horns().cacheSize() == 50,
      "reload mutated the previous settings or ignored cache disable");
  }

  private static void verifyPermissionDefaults() throws Exception {
    String pluginYml;
    try (InputStream input = MediaFeatureSecurityRegressionTest.class
      .getClassLoader().getResourceAsStream("plugin.yml")) {
      check(input != null, "bundled plugin.yml is missing");
      pluginYml = new String(input.readAllBytes(), StandardCharsets.UTF_8);
    }

    check(permissionDefault(pluginYml, "crabutilities.media.create.remote.youtube").equals("true"),
      "YouTube creation must remain public by default");
    check(permissionDefault(pluginYml, "crabutilities.media.create.remote.soundcloud").equals("true"),
      "SoundCloud creation must remain public by default");
    check(permissionDefault(pluginYml, "crabutilities.media.create.remote.spotify").equals("true"),
      "Spotify creation must be public by default");
    check(!pluginYml.contains("crabutilities.media.create.remote.http")
        && !loadMedia().contains("media.creation.remote.http"), "generic HTTP creation is still advertised");
    check(!pluginYml.contains("customdiscs."),
      "legacy permission nodes must not remain public");
    check(!pluginYml.contains("provides: [CustomDiscs]"),
      "Crab Utilities must not advertise the removed standalone plugin identity");
  }

  private static YamlConfiguration loadMedia() throws Exception {
    YamlConfiguration config = new YamlConfiguration();
    try (InputStream input = MediaFeatureSecurityRegressionTest.class
      .getClassLoader().getResourceAsStream("modules/media.yml")) {
      check(input != null, "bundled modules/media.yml is missing");
      config.loadFromString(new String(input.readAllBytes(), StandardCharsets.UTF_8));
    }
    return config;
  }

  private static void verifyMessagesAreNotConfigurable() throws Exception {
    check(!loadMedia().contains("media.messages"),
      "media messages remain configurable in the bundled config");
  }

  private static void verifyEnableOwnsInitialisation() throws Exception {
    check(MediaFeature.class.getDeclaredMethod("enable", CrabUtilities.class) != null,
      "media enable no longer accepts the owning plugin instance");
    try {
      MediaFeature.class.getDeclaredMethod("enable");
      throw new AssertionError("media enable can still run without initialising its plugin state");
    } catch (NoSuchMethodException expected) {
      // The lifecycle-safe overload is the only supported entry point.
    }
  }

  private static void verifySinkTimeAuthorisation() {
    Set<String> authorised = Set.of(
      "crabutilities.media.create",
      "crabutilities.media.create.remote",
      "crabutilities.media.create.remote.youtube");
    check(RemoteMediaSecurity.canCreate(authorised::contains, MediaSourceKind.YOUTUBE),
      "fully authorised YouTube creation was rejected");

    check(!RemoteMediaSecurity.canCreate(
        permission -> authorised.contains(permission) && !permission.equals("crabutilities.media.create"),
        MediaSourceKind.YOUTUBE),
      "revoked base permission still authorised a stale dialog callback");
    check(!RemoteMediaSecurity.canCreate(
        permission -> authorised.contains(permission)
          && !permission.equals("crabutilities.media.create.remote"),
        MediaSourceKind.YOUTUBE),
      "revoked remote-media parent still authorised disc or horn creation");
    check(!RemoteMediaSecurity.canCreate(
        permission -> authorised.contains(permission)
          && !permission.equals("crabutilities.media.create.remote.youtube"),
        MediaSourceKind.YOUTUBE),
      "provider-specific policy was not retained");
  }

  private static void verifyNumericBounds() {
    check(RemoteMediaSecurity.isValidDiscSettings(0f, 4, 4, 32),
      "lower configured disc bounds were rejected");
    check(RemoteMediaSecurity.isValidDiscSettings(2f, 32, 4, 32),
      "upper configured disc bounds were rejected");
    check(!RemoteMediaSecurity.isValidDiscSettings(Float.NaN, 24, 4, 32),
      "NaN disc volume was accepted");
    check(!RemoteMediaSecurity.isValidDiscSettings(Float.POSITIVE_INFINITY, 24, 4, 32),
      "infinite disc volume was accepted");
    check(!RemoteMediaSecurity.isValidDiscSettings(Float.MAX_VALUE, 24, 4, 32),
      "oversized disc volume was accepted");
    check(!RemoteMediaSecurity.isValidDiscSettings(1f, 3, 4, 32),
      "below-minimum disc distance was accepted");
    check(!RemoteMediaSecurity.isValidDiscSettings(1f, Integer.MAX_VALUE, 4, 32),
      "oversized disc distance was accepted");
    check(RemoteMediaSecurity.playbackDistance(Integer.MAX_VALUE, 24, 4, 32) == 32,
      "stored oversized distance escaped playback-time bounds");
    check(RemoteMediaSecurity.playbackDistance(0, 24, 4, 32) == 24,
      "legacy default-distance behaviour changed");
  }

  private static String permissionDefault(String yaml, String permission) {
    String header = "  " + permission + ":";
    boolean inPermission = false;
    for (String line : yaml.lines().toList()) {
      if (line.equals(header)) {
        inPermission = true;
        continue;
      }
      if (inPermission && line.startsWith("  ") && !line.startsWith("    ")) break;
      if (!inPermission) continue;
      String trimmed = line.trim();
      if (trimmed.startsWith("default:")) return trimmed.substring("default:".length()).trim();
    }
    throw new AssertionError((inPermission ? "missing default for permission " : "missing permission ")
      + permission);
  }

  private static void check(boolean condition, String message) {
    if (!condition) throw new AssertionError(message);
  }
}
