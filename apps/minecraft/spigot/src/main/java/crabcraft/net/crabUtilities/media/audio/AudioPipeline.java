package crabcraft.net.crabUtilities.media.audio;

import crabcraft.net.crabUtilities.media.file.MediaConfig;

import java.io.IOException;
import java.util.function.BooleanSupplier;

/** One proxy and resolver per trust boundary. Player media never uses the private lofi route. */
final class AudioPipeline implements AutoCloseable {
  private final String ffmpeg;
  private final BinaryProvisioner.Extractor ytDlp;
  private final MediaDestinationPolicy policy;
  private final MediaPolicyProxy proxy;
  private volatile TrackResolver resolver;

  AudioPipeline(String ffmpeg, BinaryProvisioner.Extractor ytDlp, MediaDestinationPolicy policy,
                MediaConfig.Providers settings) throws IOException {
    this.ffmpeg = ffmpeg;
    this.ytDlp = ytDlp;
    this.policy = policy;
    proxy = new MediaPolicyProxy(policy, settings.proxy());
    resolver = new TrackResolver(ytDlp, policy, proxy, settings);
  }

  void reload(MediaConfig.Providers settings, MediaPolicyProxy.Upstream upstream) {
    proxy.reconfigure(upstream);
    resolver = new TrackResolver(ytDlp, policy, proxy, settings);
  }

  TrackResolver.ResolvedTrack resolve(String source) {
    return resolver.resolve(source);
  }

  /** Disc hits precede DNS, extractor and signed-URL lookup, including after a restart. */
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
    var key = current.key(source);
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
    var lookup = current.lookup(key, source, refresh);
    for (int attempt = 0; lookup.track() != null && !cancelled.getAsBoolean(); attempt++) {
      var track = lookup.track();
      var recording = cache == null ? null : cache.begin(key, track);
      FfmpegPcmStream pcm;
      try {
        pcm = FfmpegPcmStream.stream(ffmpeg, track, volume, policy, proxy, maxSeconds, recording);
      } catch (IOException | RuntimeException e) {
        if (recording != null) recording.finish(0);
        throw e;
      }
      var opened = ready(track, pcm, cancelled);
      if (opened != null || cancelled.getAsBoolean()) return opened;
      // Only retry stale links or unsupported stream-copy formats before any audio was heard.
      if (attempt == 0 && lookup.cached() && !source.equals(track.streamUrl())) {
        current.invalidate(key, track);
        lookup = current.lookup(key, source, false);
        continue;
      }
      if (recording != null) {
        var plain = FfmpegPcmStream.stream(ffmpeg, track, volume, policy, proxy, maxSeconds, null);
        opened = ready(track, plain, cancelled);
        if (opened != null || cancelled.getAsBoolean()) return opened;
      }
      current.backoff(key, track);
      throw new IOException("FFmpeg produced no audio");
    }
    return null;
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

  @Override public void close() {
    proxy.close();
  }
}
