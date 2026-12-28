package crabcraft.net.crabUtilities.media.audio;

import crabcraft.net.crabUtilities.media.audio.TrackResolver.ResolvedTrack;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** 48 kHz mono PCM, in the 20 ms frames expected by Simple Voice Chat. */
public final class FfmpegPcmStream implements AutoCloseable {
  static final int FRAME_SAMPLES = 960;
  static final int FRAME_BYTES = FRAME_SAMPLES * Short.BYTES;
  static final int FRAMES_PER_SECOND = 50;
  private static final int START_FRAMES = 5;
  private static final long STALL_NANOS = TimeUnit.SECONDS.toNanos(15);
  private static final short[] END = new short[0];

  private final Process process;
  private final Process downloader;
  private final int clipSeconds;
  private final DiscAudioCache.Recording recording;
  private final Thread reader;
  private final ArrayBlockingQueue<short[]> queue = new ArrayBlockingQueue<>(FRAMES_PER_SECOND);
  private final CountDownLatch ready = new CountDownLatch(1);
  private volatile boolean closed;
  private boolean successful;
  private volatile boolean atEnd;
  private long stalledSince;

  FfmpegPcmStream(Process process) {
    this(process, null, 0, null);
  }

  private FfmpegPcmStream(Process process, Process downloader, int clipSeconds, DiscAudioCache.Recording recording) {
    this.downloader = downloader;
    this.clipSeconds = clipSeconds;
    this.process = process;
    this.recording = recording;
    if (recording != null) recording.start(process.getErrorStream());
    reader = Thread.ofVirtual().name("CD-ffmpeg-reader").start(this::readLoop);
  }

  static FfmpegPcmStream stream(String path, TrackResolver.Input source, float volume,
                                MediaPolicyProxy proxy, int maxSeconds, DiscAudioCache.Recording recording)
      throws IOException {
    if (!Float.isFinite(volume)) throw new IOException("audio volume must be finite");
    if (source.downloader() == null) {
      String route = proxy.url();
      var builder = MediaProcess.builder(command(path, source.track(), volume, route, maxSeconds));
      builder.environment().put("http_proxy", route);
      builder.environment().put("https_proxy", route);
      return new FfmpegPcmStream(builder.redirectError(ProcessBuilder.Redirect.DISCARD).start());
    }
    return pipe(path, source.downloader().getInputStream(), source.downloader(), null, volume, maxSeconds, recording);
  }

  static FfmpegPcmStream replay(String path, DiscAudioCache.Hit hit, float volume) throws IOException {
    return pipe(path, hit.audio(), null, hit.container().format, volume, 0, null);
  }

  // Cached and online audio follow the same decoder path. Neither may open nested URLs or files.
  private static FfmpegPcmStream pipe(String path, InputStream audio, Process downloader, String format,
                                      float volume, int seconds, DiscAudioCache.Recording recording) throws IOException {
    if (!Float.isFinite(volume)) throw new IOException("audio volume must be finite");
    var args = new ArrayList<>(List.of(path, "-nostdin", "-hide_banner", "-loglevel", "quiet",
      "-protocol_whitelist", "pipe"));
    if (format != null) args.addAll(List.of("-f", format));
    args.addAll(List.of("-i", "pipe:0"));
    pcmOutput(args, volume, seconds);
    if (recording != null) {
      // FD 2 carries only compressed audio, prior to the volume filter.
      args.addAll(List.of("-map", "0:a:0", "-map_metadata", "-1", "-map_metadata:s:a", "-1",
        "-map_chapters", "-1", "-c:a", "copy", "-f", recording.container.format, "pipe:2"));
    }
    var builder = MediaProcess.builder(args);
    if (recording == null) builder.redirectError(ProcessBuilder.Redirect.DISCARD);
    var decoder = builder.start();
    Thread.ofVirtual().name("CD-audio-pipe").start(() -> {
      try (audio; var input = decoder.getOutputStream()) {
        audio.transferTo(input);
      } catch (IOException ignored) {
        // Stopping or reaching the horn limit closes the decoder pipe.
        MediaProcess.stop(downloader);
      }
    });
    return new FfmpegPcmStream(decoder, downloader, seconds, recording);
  }

  static List<String> command(String ffmpegPath, ResolvedTrack track, float volume,
                              String policyProxyUrl, int maxSeconds) {
    List<String> command = new ArrayList<>(List.of(
      ffmpegPath, "-nostdin", "-hide_banner", "-loglevel", "error",
      "-protocol_whitelist", "http,https,tls,tcp,crypto,httpproxy,data",
      "-rw_timeout", "15000000", "-http_proxy", policyProxyUrl,
      "-reconnect", "1", "-reconnect_streamed", "1", "-reconnect_delay_max", "5"));
    if (track.userAgent() != null) command.addAll(List.of("-user_agent", track.userAgent()));
    command.addAll(List.of("-i", track.streamUrl()));
    pcmOutput(command, volume, maxSeconds);
    return command;
  }

  private static void pcmOutput(List<String> command, float volume, int maxSeconds) {
    command.addAll(List.of("-map", "0:a:0", "-vn", "-sn", "-dn"));
    if (volume != 1f) {
      command.add("-af");
      command.add("volume=" + Math.clamp(volume, 0f, 2f));
    }
    if (maxSeconds > 0) {
      command.add("-t");
      command.add(String.valueOf(maxSeconds));
    }
    command.addAll(List.of("-f", "s16le", "-ar", "48000", "-ac", "1", "pipe:1"));
  }

  /** Wait off the server and voice threads for 100 ms of audio, or a shorter complete clip. */
  boolean awaitReady(BooleanSupplier cancelled) throws InterruptedException {
    long deadline = System.nanoTime() + STALL_NANOS;
    while (!cancelled.getAsBoolean() && !closed && System.nanoTime() < deadline) {
      if (ready.await(100, TimeUnit.MILLISECONDS)) {
        short[] first = queue.peek();
        return !closed && first != null && first != END;
      }
    }
    return false;
  }

  /** Prewarming has no playback clock. Block for real frames and bound the total decode time. */
  List<short[]> readClip(int maxFrames) throws InterruptedException {
    long deadline = System.nanoTime() + STALL_NANOS + TimeUnit.MILLISECONDS.toNanos(maxFrames * 20L);
    List<short[]> clip = new ArrayList<>(maxFrames);
    while (!closed && clip.size() <= maxFrames) {
      short[] frame = queue.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
      if (frame == null) break;
      if (frame == END) return successful && !closed ? clip : List.of();
      clip.add(frame);
    }
    return List.of();
  }

  public boolean endedCleanly() {
    return atEnd && successful && !closed;
  }

  public Supplier<short[]> frames() {
    return () -> nextFrame(null);
  }

  /** Tee real decoded frames into a horn clip. Never cache underrun silence or an aborted stream. */
  Supplier<short[]> recording(int maxFrames, Consumer<List<short[]>> onComplete) {
    return new Supplier<>() {
      private List<short[]> clip = new ArrayList<>();

      @Override public short[] get() {
        short[] frame = nextFrame(clip);
        if (clip != null && clip.size() > maxFrames) clip = null;
        if (frame == null && clip != null) {
          List<short[]> completed = clip;
          clip = null;
          if (endedCleanly() && !completed.isEmpty()) onComplete.accept(completed);
        }
        return frame;
      }
    };
  }

  private short[] nextFrame(List<short[]> clip) {
    if (closed || atEnd) return null;
    try {
      short[] frame = queue.poll(20, TimeUnit.MILLISECONDS);
      if (closed) return null;
      if (frame == END) {
        atEnd = true;
        return null;
      }
      if (frame == null) {
        long now = System.nanoTime();
        if (stalledSince == 0) stalledSince = now;
        return now - stalledSince < STALL_NANOS ? new short[FRAME_SAMPLES] : null;
      }
      stalledSince = 0;
      if (clip != null) clip.add(frame);
      return frame;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return null;
    }
  }

  private void readLoop() {
    byte[] buffer = new byte[FRAME_BYTES];
    var samples = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
    int count = 0;
    try (InputStream input = process.getInputStream()) {
      while (!closed) {
        int bytes = input.readNBytes(buffer, 0, buffer.length);
        if (bytes == 0) break;
        // FFmpeg supplies whole little-endian samples. A partial sample means a truncated stream.
        if (bytes % Short.BYTES != 0) return;
        short[] frame = new short[FRAME_SAMPLES];
        samples.get(0, frame, 0, bytes / Short.BYTES);
        queue.put(frame);
        if (++count == START_FRAMES) ready.countDown();
      }
      successful = count > 0 && !closed && process.waitFor(1, TimeUnit.SECONDS) && process.exitValue() == 0;
      // A horn intentionally closes the input at its duration limit. Never cache truncated downloads.
      if (successful && downloader != null && (clipSeconds == 0 || count < clipSeconds * FRAMES_PER_SECOND)) {
        successful = downloader.waitFor(3, TimeUnit.SECONDS) && downloader.exitValue() == 0;
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (IOException ignored) {
      // Stopping playback closes the pipe.
    } finally {
      MediaProcess.stop(downloader);
      if (recording != null) recording.finish(successful && !closed ? count : 0);
      // Queue EOF after every real frame even when the buffer is full. close() interrupts a blocked put.
      try {
        if (!closed) queue.put(END);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      } finally {
        // A short or empty stream must expose EOF before waking the playback thread.
        ready.countDown();
      }
    }
  }

  @Override public void close() {
    closed = true;
    reader.interrupt();
    process.destroyForcibly();
    MediaProcess.stop(downloader);
    queue.clear();
    queue.offer(END);
    ready.countDown();
  }
}
