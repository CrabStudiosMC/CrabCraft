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

  TrackResolver.ResolvedTrack resolve(String source) throws InterruptedException {
    return resolver.resolve(source);
  }

  /** Disc hits precede DNS, extractor and signed-URL lookup, including after a restart. */
  AudioEngine.OpenedStream openDisc(String source, float volume, DiscAudioCache cache,
                                   BooleanSupplier cancelled) throws IOException, InterruptedException {
    return open(source, volume, 0, cancelled, cache);
  }

  AudioEngine.OpenedStream open(String source, float volume, int maxSeconds,
                               BooleanSupplier cancelled) throws IOException, InterruptedException {
    return open(source, volume, maxSeconds, cancelled, null);
  }

  private AudioEngine.OpenedStream open(String source, float volume, int maxSeconds,
                                       BooleanSupplier cancelled, DiscAudioCache cache)
      throws IOException, InterruptedException {
    if (cancelled.getAsBoolean()) return null;
    TrackResolver current = resolver;
    var key = cache == null ? null : current.key(source);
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
    // Discs and horns use one yt-dlp session for metadata and audio. CrabFM may be a live manifest.
    var input = current.open(source, cache != null || maxSeconds > 0, cancelled);
    if (input == null) return null;
    var recording = cache != null && input.downloader() != null ? cache.begin(key, input.track()) : null;
    FfmpegPcmStream pcm;
    try {
      pcm = FfmpegPcmStream.stream(ffmpeg, input, volume, proxy, maxSeconds, recording);
    } catch (IOException | RuntimeException e) {
      input.close();
      if (recording != null) recording.finish(0);
      throw e;
    }
    var opened = ready(input.track(), pcm, cancelled);
    // yt-dlp may have already reported the upstream failure after delivering metadata.
    if (opened == null && !cancelled.getAsBoolean() && !current.recentlyFailed(source)) {
      throw new IOException("no audio received from media source");
    }
    return opened;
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
