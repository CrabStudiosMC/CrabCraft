package crabcraft.net.crabUtilities.media.audio;

import crabcraft.net.crabUtilities.media.MediaFeature;
import crabcraft.net.crabUtilities.media.VoiceMediaRegistry;
import crabcraft.net.crabUtilities.media.item.MediaItemCodec;
import crabcraft.net.crabUtilities.media.util.RemoteMediaSecurity;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.audiochannel.AudioChannel;
import de.maxhenkel.voicechat.api.audiochannel.AudioPlayer;
import de.maxhenkel.voicechat.api.opus.OpusEncoder;
import de.maxhenkel.voicechat.api.opus.OpusEncoderMode;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.block.Jukebox;
import org.bukkit.craftbukkit.block.CraftJukebox;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

public final class AudioEngine {
  static final int AUDIO_WORK_QUEUE_CAPACITY = 16;
  static final int MAX_ACTIVE_AUDIO_SESSIONS = 8;

  private final MediaFeature plugin;
  private final Map<UUID, Session> discs = new ConcurrentHashMap<>();
  private final Map<UUID, Session> horns = new ConcurrentHashMap<>();
  private final Set<HornAudioCache.Key> warming = ConcurrentHashMap.newKeySet();
  private final ThreadPoolExecutor executor = createAudioExecutor();
  private final SessionLimiter sessionLimiter = new SessionLimiter(MAX_ACTIVE_AUDIO_SESSIONS);
  private final CountDownLatch provisioned = new CountDownLatch(1);
  private volatile AudioPipeline media;
  private volatile AudioPipeline lofi;
  private HornAudioCache hornCache;
  private DiscAudioCache discCache;

  public AudioEngine(MediaFeature plugin) {
    this.plugin = plugin;
  }

  static ThreadPoolExecutor createAudioExecutor() {
    int workers = Math.clamp(Runtime.getRuntime().availableProcessors(), 2, 4);
    var executor = new ThreadPoolExecutor(workers, workers, 30L, TimeUnit.SECONDS,
      new ArrayBlockingQueue<>(AUDIO_WORK_QUEUE_CAPACITY),
      Thread.ofPlatform().daemon().name("CD-AudioEngine-", 1).factory());
    executor.allowCoreThreadTimeOut(true);
    return executor;
  }

  static boolean executeIfCapacity(ExecutorService executor, Runnable task) {
    try {
      executor.execute(task);
      return true;
    } catch (RejectedExecutionException ignored) {
      return false;
    }
  }

  public static AudioEngine getInstance() {
    return MediaFeature.get().audio();
  }

  public void start() {
    start(() -> {});
  }

  public void start(Runnable onReady) {
    executor.execute(() -> {
      BinaryProvisioner binaries;
      try {
        binaries = new BinaryProvisioner();
        if (binaries.getFfmpegPath() != null) provision(binaries);
      } catch (IOException | RuntimeException e) {
        MediaFeature.error("Could not initialise audio: {}", e.getMessage());
        return;
      } finally {
        provisioned.countDown();
      }
      if (isReady()) onReady.run();
      if (isReady() && binaries.extractor() != null) {
        // Direct files can already play while the optional runtime is being installed.
        binaries.extractor().runtime(plugin.getMediaConfig().providers().jsRuntime());
        if (isReady()) binaries.refreshCachedExtractor();
      }
    });
  }

  private synchronized void provision(BinaryProvisioner binaries) throws IOException {
    if (executor.isShutdown()) return;
    var config = plugin.getMediaConfig();
    hornCache = new HornAudioCache(new File(plugin.getDataFolder(), "horn-cache"), config.horns().cacheSize());
    discCache = new DiscAudioCache(plugin.getDataFolder().toPath().resolve("disc-cache"),
      config.discs().cache(), Clock.systemUTC());
    var playerMedia = new AudioPipeline(binaries.getFfmpegPath(), binaries.extractor(),
      new MediaDestinationPolicy(), config.providers());
    try {
      lofi = new AudioPipeline(binaries.getFfmpegPath(), binaries.extractor(),
        MediaDestinationPolicy.forTrustedLofiConfiguration(), config.providers());
      media = playerMedia;
    } catch (IOException e) {
      playerMedia.close();
      throw e;
    }
  }

  public synchronized boolean reloadMediaPolicy() {
    if (media == null) return true;
    var config = plugin.getMediaConfig();
    hornCache.setMaxFiles(config.horns().cacheSize());
    discCache.configure(config.discs().cache());
    executeIfCapacity(executor, discCache::maintain);
    try {
      // Resolve the operator's proxy once before changing either live route.
      var upstream = MediaPolicyProxy.parseUpstream(new MediaDestinationPolicy(), config.providers().proxy());
      media.reload(config.providers(), upstream);
      lofi.reload(config.providers(), upstream);
      return true;
    } catch (IOException e) {
      MediaFeature.error("Could not reload media network settings: {}", e.getMessage());
      return false;
    }
  }

  public boolean isReady() {
    return media != null && !executor.isShutdown();
  }

  /** Only the administrator-configured CrabFM source may use the private-network policy. */
  public OpenedStream openLofiStream(String identifier, float volume, boolean refresh)
      throws IOException, InterruptedException {
    provisioned.await();
    AudioPipeline pipeline = lofi;
    return pipeline == null ? null : pipeline.open(identifier, volume, 0, refresh, executor::isShutdown);
  }

  public record OpenedStream(TrackResolver.ResolvedTrack track, FfmpegPcmStream pcm)
    implements AutoCloseable {
    @Override public void close() { pcm.close(); }
  }

  public synchronized void shutdown() {
    executor.shutdownNow();
    provisioned.countDown();
    discs.values().forEach(Session::stop);
    horns.values().forEach(Session::stop);
    if (media != null) media.close();
    if (lofi != null) lofi.close();
  }

  public boolean hasActiveDiscs() {
    return !discs.isEmpty();
  }

  public boolean isPlaying(UUID id) {
    return discs.containsKey(id);
  }

  public boolean isPlaying(Block block) {
    return hasActiveDiscs() && isPlaying(MediaItemCodec.playbackId(block));
  }

  public boolean resume(Jukebox jukebox, BiConsumer<Jukebox, Boolean> onComplete) {
    if (!play(jukebox.getBlock(), MediaItemCodec.readDisc(jukebox.getRecord()), null, onComplete)) return false;
    // A restored clock can be one tick from advancing, before the first display task.
    if (jukebox instanceof CraftJukebox craft) {
      JukeboxDisplay.keepPlaying(craft.getBlockEntity().getSongPlayer());
    }
    return true;
  }

  public boolean play(Block block, MediaItemCodec.DiscData disc, @Nullable Player requester,
                      BiConsumer<Jukebox, Boolean> onComplete) {
    UUID id = MediaItemCodec.playbackId(block);
    if (isPlaying(id)) return false;
    var api = VoiceMediaRegistry.getInstance().serverApi();
    if (!isReady() || api == null || !RemoteMediaSecurity.isValidVolume(disc.volume())) {
      return reject(requester, "error.play.audio-load");
    }
    var config = plugin.getMediaConfig().discs();
    int distance = RemoteMediaSecurity.playbackDistance(disc.range(), config.defaultRange(), config.min(), config.max());
    var position = api.createPosition(block.getX() + 0.5, block.getY() + 0.5, block.getZ() + 0.5);
    var level = api.fromServerLevel(block.getWorld());
    var channel = api.createLocationalAudioChannel(UUID.randomUUID(), level, position);
    if (channel == null) return reject(requester, "error.play.audio-load");
    channel.setCategory(VoiceMediaRegistry.MUSIC_DISC_CATEGORY);
    channel.setDistance(distance);

    var display = new JukeboxDisplay(block, disc,
      () -> api.getPlayersInRange(level, position, distance), onComplete);
    var session = new Session(id, api, disc.source(), channel,
      config.volume() * disc.volume(), 0, display);
    if (!session.submit()) return reject(requester, "error.play.busy");
    Bukkit.getScheduler().runTaskTimer(plugin.getJavaPlugin(), task -> {
      if (!session.active()) task.cancel();
      else if (!display.tick()) session.stop();
    }, 1L, 20L);
    return true;
  }

  private boolean reject(@Nullable Player requester, String message) {
    if (requester != null) requester.sendMessage(plugin.getMessages().component(message));
    return false;
  }

  public void stopPlaying(UUID id) {
    Session session = discs.get(id);
    if (session != null) session.stop();
  }

  public void stopHorn(UUID playerId) {
    Session session = horns.get(playerId);
    if (session != null) session.stop();
  }

  public boolean playHorn(Player player, String source, float volume) {
    var api = VoiceMediaRegistry.getInstance().serverApi();
    if (!isReady() || api == null || !RemoteMediaSecurity.isValidVolume(volume)) {
      return reject(player, "error.play.audio-load");
    }
    UUID id = player.getUniqueId();
    stopHorn(id);
    var config = plugin.getMediaConfig().horns();
    var channel = api.createEntityAudioChannel(UUID.randomUUID(), api.fromEntity(player));
    if (channel == null) return reject(player, "error.play.audio-load");
    channel.setCategory(VoiceMediaRegistry.GOAT_HORN_CATEGORY);
    channel.setDistance(config.range());
    var session = new Session(id, api, source, channel, config.volume() * volume, config.maxSeconds(), null);
    if (!session.submit()) return reject(player, "error.play.busy");
    return true;
  }

  /** Warm complete clips off-thread. Player-facing callbacks always run on the server thread. */
  public void prewarmHornAsync(String source, float volume, Consumer<TrackResolver.ResolvedTrack> consumer) {
    if (!isReady()) return;
    int seconds = plugin.getMediaConfig().horns().maxSeconds();
    var key = new HornAudioCache.Key(source, volume, seconds);
    if (!warming.add(key)) return;
    if (!executeIfCapacity(executor, () -> {
      try {
        if (hornCache.has(key) || !hornCache.enabled(seconds)) {
          var track = media.resolve(source);
          onMain(() -> consumer.accept(track));
          return;
        }
        try (var opened = media.open(source, volume, seconds, false, executor::isShutdown)) {
          if (opened == null) return;
          onMain(() -> consumer.accept(opened.track()));
          hornCache.write(key, opened.pcm().readClip(key.maxFrames()));
        }
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      } catch (IOException e) {
        MediaFeature.debug("Horn pre-warm failed: {}", e.getMessage());
      } finally {
        warming.remove(key);
      }
    })) warming.remove(key);
  }

  private void onMain(Runnable action) {
    if (Bukkit.isPrimaryThread()) action.run();
    else if (!executor.isShutdown() && plugin.getJavaPlugin().isEnabled()) {
      Bukkit.getScheduler().runTask(plugin.getJavaPlugin(), action);
    }
  }

  /** One owner for the voice player, encoder, optional decoder and session permit. */
  private final class Session {
    private final UUID id;
    private final VoicechatServerApi api;
    private final String source;
    private final AudioChannel channel;
    private final float volume;
    private final int maxSeconds;
    private final JukeboxDisplay display;
    private final Map<UUID, Session> owners;
    private OpenedStream stream;
    private OpusEncoder encoder;
    private AudioPlayer player;

    Session(UUID id, VoicechatServerApi api, String source, AudioChannel channel,
            float volume, int maxSeconds, JukeboxDisplay display) {
      this.id = id;
      this.api = api;
      this.source = source;
      this.channel = channel;
      this.volume = volume;
      this.maxSeconds = maxSeconds;
      this.display = display;
      owners = display == null ? horns : discs;
    }

    boolean active() {
      return owners.get(id) == this;
    }

    boolean submit() {
      if (!sessionLimiter.tryAcquire()) return false;
      if (owners.putIfAbsent(id, this) != null) {
        sessionLimiter.release();
        return false;
      }
      if (executeIfCapacity(executor, this::start)) return true;
      stop();
      return false;
    }

    void start() {
      if (!active()) return;
      try {
        var key = hornCache.enabled(maxSeconds) ? new HornAudioCache.Key(source, volume, maxSeconds) : null;
        var cached = key == null ? null : hornCache.read(key);
        if (cached != null) {
          begin(null, cached);
          return;
        }
        var opened = display == null
          ? media.open(source, volume, maxSeconds, false, () -> !active())
          : media.openDisc(source, volume, discCache, () -> !active());
        if (opened == null) {
          finish("error.play.no-matches");
          return;
        }
        var frames = key == null ? opened.pcm().frames() : opened.pcm().recording(key.maxFrames(),
          clip -> executeIfCapacity(executor, () -> hornCache.write(key, clip)));
        begin(opened, frames);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        stop();
      } catch (Exception e) {
        if (active()) MediaFeature.warn("Could not start media playback: {}", e.getMessage());
        finish("error.play.while-playing");
      }
    }

    private synchronized void begin(OpenedStream opened, Supplier<short[]> frames) {
      if (!active()) {
        if (opened != null) opened.close();
        return;
      }
      stream = opened;
      encoder = api.createEncoder(OpusEncoderMode.AUDIO);
      player = api.createAudioPlayer(channel, encoder, frames);
      player.setOnStopped(() -> {
        if (display == null) stop();
        else if (active()) onMain(() -> {
          if (opened.pcm().endedCleanly()) finish(null, true);
          else finish("error.play.while-playing");
        });
      });
      player.startPlaying();
      if (display != null) {
        display.nowPlaying = plugin.getMessages().component("now-playing", Component.text(opened.track().title()));
      }
    }

    void stop() {
      finish(null);
    }

    void finish(String error) {
      finish(error, false);
    }

    private void finish(String error, boolean completed) {
      synchronized (this) {
        // A late completion must not stop the next disc or horn using the same ID.
        if (!owners.remove(id, this)) return;
      }
      sessionLimiter.release();
      if (player != null) try { player.stopPlaying(); } catch (Exception ignored) {}
      if (stream != null) stream.close();
      if (encoder != null) try { encoder.close(); } catch (Exception ignored) {}
      // Cancellation (ejection, break or replacement) must never advance a playlist.
      if (completed) display.complete(true);
      else if (error != null) onMain(() -> {
        if (owners.containsKey(id)) return;
        message(error);
        if (display != null) display.complete(false);
      });
    }

    private void message(String key) {
      var component = plugin.getMessages().component(key);
      if (display != null) display.message(component);
      else {
        Player player = Bukkit.getPlayer(id);
        if (player != null) player.sendMessage(component);
      }
    }
  }

  static final class SessionLimiter {
    private final Semaphore permits;

    SessionLimiter(int maximumSessions) {
      if (maximumSessions < 1) throw new IllegalArgumentException("maximumSessions must be positive");
      permits = new Semaphore(maximumSessions);
    }

    boolean tryAcquire() { return permits.tryAcquire(); }
    void release() { permits.release(); }
    int availablePermits() { return permits.availablePermits(); }
  }
}
