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

  /** Retry only a previously cached indirect URL, and only before any audio reached the player. */
  AudioEngine.OpenedStream open(String source, float volume, int maxSeconds, boolean refresh,
                               BooleanSupplier cancelled) throws IOException, InterruptedException {
    TrackResolver current = resolver;
    var lookup = current.lookup(source, refresh);
    for (int attempt = 0; lookup.track() != null && !cancelled.getAsBoolean(); attempt++) {
      var track = lookup.track();
      var pcm = new FfmpegPcmStream(ffmpeg, track, volume, policy, proxy, maxSeconds);
      boolean ready = false;
      try {
        ready = pcm.awaitReady(cancelled);
        if (ready) return new AudioEngine.OpenedStream(track, pcm);
      } finally {
        if (!ready) pcm.close();
      }
      if (cancelled.getAsBoolean()) return null;
      if (attempt != 0 || !lookup.cached() || source.equals(track.streamUrl())) {
        current.backoff(source, track);
        throw new IOException("FFmpeg produced no audio");
      }
      current.invalidate(source, track);
      lookup = current.lookup(source, false);
    }
    return null;
  }

  @Override public void close() {
    proxy.close();
  }
}
