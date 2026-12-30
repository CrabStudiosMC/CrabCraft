package crabcraft.net.crabUtilities.media.audio;

import crabcraft.net.crabUtilities.media.file.MediaConfig;
import crabcraft.net.crabUtilities.media.source.MediaSourceKind;

import java.io.IOException;
import java.util.function.BooleanSupplier;

final class AudioPipeline {
  private final String ffmpeg;
  private volatile TrackResolver resolver;

  AudioPipeline(String ffmpeg, MediaConfig.Providers settings) {
    this.ffmpeg = ffmpeg;
    reload(settings);
  }

  void reload(MediaConfig.Providers settings) {
    resolver = new TrackResolver(settings);
  }

  TrackResolver.ResolvedTrack resolve(String source) {
    return MediaSourceKind.forUrl(source) == null ? null : resolver.resolve(source);
  }

  /** Completed discs can play while the node is offline. */
  AudioEngine.OpenedStream openDisc(String source, float volume, DiscAudioCache cache,
                                   BooleanSupplier cancelled) throws IOException, InterruptedException {
    return open(source, volume, 0, false, cancelled, cache);
  }

  AudioEngine.OpenedStream open(String source, float volume, int maxSeconds, boolean refresh,
                               BooleanSupplier cancelled) throws IOException, InterruptedException {
    return open(source, volume, maxSeconds, refresh, cancelled, null);
  }

  private AudioEngine.OpenedStream open(String source, float volume, int maxSeconds, boolean refresh,
                                       BooleanSupplier cancelled, DiscAudioCache cache)
      throws IOException, InterruptedException {
    if (cancelled.getAsBoolean()) return null;
    TrackResolver current = resolver;
    if (MediaSourceKind.forUrl(source) == null) return null;
    var key = new TrackCache.Key(source);
    if (cache != null) {
      var hit = cache.read(key);
      if (hit != null) {
        FfmpegPcmStream pcm;
        try {
          pcm = FfmpegPcmStream.replay(ffmpeg, hit, volume);
        } catch (IOException | RuntimeException e) {
          hit.audio().close();
          throw e;
        }
        var opened = ready(hit.track(), pcm, cancelled);
        if (opened != null || cancelled.getAsBoolean()) return opened;
        cache.invalidate(key);
      }
    }
    if (cancelled.getAsBoolean()) return null;
    var lookup = current.lookup(key, refresh);
    if (lookup.drmProtected()) throw new TrackResolver.DrmException();
    var track = lookup.track();
    if (track == null || cancelled.getAsBoolean()) return null;
    var recording = cache == null ? null : cache.begin(key, track);
    FfmpegPcmStream pcm;
    try {
      pcm = FfmpegPcmStream.stream(ffmpeg, track, volume, maxSeconds, recording, cache != null);
    } catch (IOException | RuntimeException e) {
      if (recording != null) recording.finish(0);
      current.backoff(key, track);
      throw e;
    }
    var opened = ready(track, pcm, cancelled);
    if (opened != null || cancelled.getAsBoolean()) return opened;
    current.backoff(key, track);
    throw new IOException("FFmpeg produced no audio: " + pcm.diagnostic());
  }

  private static AudioEngine.OpenedStream ready(TrackResolver.ResolvedTrack track, FfmpegPcmStream pcm,
                                               BooleanSupplier cancelled) throws InterruptedException {
    boolean ready = false;
    try {
      ready = pcm.awaitReady(cancelled);
      return ready ? new AudioEngine.OpenedStream(track, pcm) : null;
    } finally {
      if (!ready) pcm.close();
    }
  }
}
