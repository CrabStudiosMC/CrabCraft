package crabcraft.net.crabUtilities.media;

import crabcraft.net.crabUtilities.CrabUtilities;
import crabcraft.net.crabUtilities.media.audio.AudioEngine;
import crabcraft.net.crabUtilities.media.command.MediaCommand;
import crabcraft.net.crabUtilities.media.event.HornPlaybackListener;
import crabcraft.net.crabUtilities.media.event.JukeboxPlaybackListener;
import crabcraft.net.crabUtilities.media.file.LegacyMediaMigration;
import crabcraft.net.crabUtilities.media.file.MediaConfig;
import crabcraft.net.crabUtilities.media.language.MediaMessages;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.util.Arrays;

/**
 * Disc, horn, and shared audio support owned by Crab Utilities.
 */
public final class MediaFeature {
  private static volatile MediaFeature instance;

  private final CrabUtilities javaPlugin;
  private final File dataFolder;
  private volatile MediaConfig config;
  private final MediaMessages language = new MediaMessages(() -> config.rules().keySet());
  private AutoCloseable packetEventsRegistration;
  private volatile AudioEngine audio;
  private boolean enabled;

  private MediaFeature(CrabUtilities javaPlugin) {
    this.javaPlugin = javaPlugin;
    this.dataFolder = new File(javaPlugin.getDataFolder(), "media");
  }

  /** Creates and enables the module during the main plugin's enable phase. */
  public static synchronized void enable(CrabUtilities javaPlugin) {
    if (instance == null || instance.javaPlugin != javaPlugin) {
      instance = new MediaFeature(javaPlugin);
    }
    MediaFeature feature = get();
    if (feature.audio != null) return;
    if (!feature.integrationAvailable("voicechat")) {
      feature.config = MediaConfig.load(javaPlugin.getConfig());
      warn("Media playback disabled: Simple Voice Chat must be installed");
      return;
    }

    if (!feature.dataFolder.exists() && !feature.dataFolder.mkdirs()) {
      warn("Failed to create media data directory {}", feature.dataFolder.getAbsolutePath());
    }
    LegacyMediaMigration.run(feature.javaPlugin, feature.dataFolder);
    feature.config = MediaConfig.load(javaPlugin.getConfig());
    feature.audio = new AudioEngine(feature);
    var jukeboxes = new JukeboxPlaybackListener(javaPlugin, feature.audio,
      () -> feature.config.discs().allowHoppers());
    feature.audio.start(() -> VoiceMediaRegistry.getInstance().whenAttached(() -> {
      // Spawn chunks may already be loaded when the decoder and voice API become available.
      if (!javaPlugin.isEnabled()) return;
      javaPlugin.getServer().getScheduler().runTask(javaPlugin, () -> {
        if (feature.enabled) jukeboxes.resumeLoadedPlaylists();
      });
    }));

    if (!feature.integrationAvailable("packetevents")) {
      warn("Disc and horn interactions disabled because PacketEvents is not installed; shared audio remains available");
      return;
    }

    try {
      feature.packetEventsRegistration = JukeboxPacketFilter.install(jukeboxes);
    } catch (LinkageError | RuntimeException exception) {
      warn("Disc and horn interactions disabled. Shared audio remains available. PacketEvents error: {}",
        exception.getMessage());
      return;
    }
    jukeboxes.register();
    javaPlugin.getServer().getPluginManager().registerEvents(new HornPlaybackListener(feature.audio), javaPlugin);
    feature.registerCommands();
    feature.enabled = true;

    info("Crab Utilities media feature enabled");
  }

  public static synchronized void disable() {
    if (instance == null) return;
    if (instance.packetEventsRegistration != null) {
      try {
        instance.packetEventsRegistration.close();
      } catch (Exception e) {
        warn("PacketEvents listener shutdown failed: {}", e.getMessage());
      }
      instance.packetEventsRegistration = null;
    }
    if (instance.audio != null) {
      instance.audio.shutdown();
      instance.audio = null;
    }
    instance.enabled = false;
    info("Crab Utilities media feature disabled");
  }

  public static MediaFeature get() {
    if (instance == null) throw new IllegalStateException("Media feature has not been loaded");
    return instance;
  }

  public CrabUtilities getJavaPlugin() { return javaPlugin; }
  public File getDataFolder() { return dataFolder; }
  public AudioEngine audio() { return audio; }
  public MediaConfig getMediaConfig() { return config; }
  public MediaMessages getMessages() { return language; }
  public boolean isEnabled() { return enabled; }

  public boolean refreshConfiguration() {
    config = MediaConfig.load(javaPlugin.getConfig());
    return audio == null || audio.reloadMediaPolicy();
  }

  private boolean integrationAvailable(String name) {
    return javaPlugin.getServer().getPluginManager().isPluginEnabled(name);
  }

  @SuppressWarnings("UnstableApiUsage")
  private void registerCommands() {
    javaPlugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
      var commands = event.registrar();
      commands.register("disc", "Create, edit, and clear playable music discs.", java.util.List.of(), MediaCommand.DISC);
      commands.register("horn", "Create, edit, and clear playable goat horns.", java.util.List.of(), MediaCommand.HORN);
      commands.register("cd", "Crab Utilities media commands.", java.util.List.of(), MediaCommand.CD);
    });
  }

  public static void debug(@NotNull String message, Object... format) {
    if (get().getMediaConfig().debug()) {
      get().javaPlugin.getSLF4JLogger().info(message, format);
    }
  }

  public static void info(@NotNull String message, Object... format) {
    get().javaPlugin.getSLF4JLogger().info(message, format);
  }

  public static void warn(@NotNull String message, Object... format) {
    get().javaPlugin.getSLF4JLogger().warn(message, format);
  }

  public static void error(@NotNull String message, @Nullable Throwable e, Object... format) {
    Object[] arguments = Arrays.copyOf(format, format.length + 1);
    arguments[format.length] = e;
    get().javaPlugin.getSLF4JLogger().error(message, arguments);
  }

  public static void error(@NotNull String message, Object... format) {
    get().javaPlugin.getSLF4JLogger().error(message, format);
  }
}
