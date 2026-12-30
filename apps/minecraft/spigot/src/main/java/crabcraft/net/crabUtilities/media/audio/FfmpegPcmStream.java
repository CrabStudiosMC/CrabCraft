package crabcraft.net.crabUtilities.media.audio;

import crabcraft.net.crabUtilities.media.audio.TrackResolver.ResolvedTrack;

import java.io.BufferedInputStream;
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
  // Up to 1.92 MB per remote disc. Cover a 15 s read timeout without delaying the first frame.
  private static final int DISC_BUFFER_SECONDS = 20;
  private static final long STALL_NANOS = TimeUnit.SECONDS.toNanos(15);
  private static final short[] END = new short[0];

  private interface Retry {
    Decoder open() throws IOException;
  }

  private static final class Decoder {
    final Process process;
    volatile String failure;

    Decoder(Process process) {
      this.process = process;
    }
  }

  private volatile Decoder decoder;
  private final long stallLimit;
  private volatile int playedFrames;
  private volatile String retryReason;
  private volatile String failure;
  private final Thread reader;
  private final ArrayBlockingQueue<short[]> queue;
  private final CountDownLatch ready = new CountDownLatch(1);
  private volatile boolean closed;
  private boolean successful;
  private volatile boolean atEnd;
  private long stalledSince;

  FfmpegPcmStream(Process process) {
    this(new Decoder(process), null, 0, null);
  }

  // Lavalink durations are rounded down to seconds. Allow another 100 ms for codec padding.
  static long minimumFrames(int seconds) {
    return (long) seconds * FRAMES_PER_SECOND - 5;
  }

  private FfmpegPcmStream(Decoder decoder, DiscAudioCache.Recording recording, long minimum, Retry retry) {
    this.decoder = decoder;
    queue = new ArrayBlockingQueue<>(FRAMES_PER_SECOND * (retry == null ? 1 : DISC_BUFFER_SECONDS));
    // Allow the 15 s HTTP read timeout to fire and leave time for a reconnect and catch-up.
    stallLimit = retry == null ? STALL_NANOS : TimeUnit.SECONDS.toNanos(45);
    if (recording != null) recording.start(decoder.process.getErrorStream());
    reader = Thread.ofVirtual().name("CD-ffmpeg-reader").start(() -> readLoop(recording, minimum, retry));
  }

  static FfmpegPcmStream stream(String path, ResolvedTrack track, float volume,
                                int maxSeconds, DiscAudioCache.Recording recording, boolean disc) throws IOException {
    Integer seconds = disc ? track.durationSeconds() : null;
    var decoder = decode(path, track, volume, maxSeconds, recording);
    return new FfmpegPcmStream(decoder, recording, seconds == null ? 0 : minimumFrames(seconds),
      seconds == null ? null : () -> decode(path, track, volume, 0, null));
  }

  private static Decoder decode(String path, ResolvedTrack track, float volume,
                                int maxSeconds, DiscAudioCache.Recording recording) throws IOException {
    if (!Float.isFinite(volume)) throw new IOException("audio volume must be finite");
    var args = pipeCommand(path, null, volume, maxSeconds);
    InputStream audio = track.lavalink().audio(track.youtubeId());
    if (recording != null) {
      var buffered = new BufferedInputStream(audio);
      String format;
      try {
        format = recording.selectFormat(buffered);
      } catch (IOException e) {
        buffered.close();
        throw e;
      }
      audio = buffered;
      // FD 2 carries only compressed audio. Copy the input before the per-disc volume filter.
      args.set(args.indexOf("-loglevel") + 1, "quiet");
      args.addAll(List.of("-map", "0:a:0", "-map_metadata", "-1", "-map_metadata:s:a", "-1",
        "-map_chapters", "-1", "-c:a", "copy", "-f", format, "pipe:2"));
    }
    ProcessBuilder builder = MediaProcess.builder(args);
    if (recording == null) builder.redirectError(ProcessBuilder.Redirect.DISCARD);
    return pipe(builder, audio);
  }

  static FfmpegPcmStream replay(String path, DiscAudioCache.Hit hit, float volume) throws IOException {
    if (!Float.isFinite(volume)) throw new IOException("audio volume must be finite");
    var args = pipeCommand(path, hit.container().format, volume, 0);
    var decoder = pipe(MediaProcess.builder(args).redirectError(ProcessBuilder.Redirect.DISCARD), hit.audio());
    return new FfmpegPcmStream(decoder, null, minimumFrames(hit.track().durationSeconds()), null);
  }

  private static List<String> pipeCommand(String path, String format, float volume, int maxSeconds) {
    var args = new ArrayList<>(List.of(path, "-nostdin", "-hide_banner", "-loglevel", "error",
      "-protocol_whitelist", "pipe"));
    if (format != null) args.addAll(List.of("-f", format));
    args.addAll(List.of("-i", "pipe:0"));
    pcmOutput(args, volume, maxSeconds);
    return args;
  }

  private static Decoder pipe(ProcessBuilder builder, InputStream audio) throws IOException {
    Decoder decoder;
    try {
      decoder = new Decoder(builder.start());
    } catch (IOException | RuntimeException e) {
      audio.close();
      throw e;
    }
    Thread.ofVirtual().name("CD-ffmpeg-input").start(() -> {
      try (audio; var input = decoder.process.getOutputStream()) {
        byte[] buffer = new byte[16 * 1024];
        while (decoder.process.isAlive()) {
          int count;
          try {
            count = audio.read(buffer);
          } catch (IOException e) {
            // Close stdin so FFmpeg drains buffered frames. Remember the failed transfer even on exit 0.
            decoder.failure = "input " + e.getClass().getSimpleName();
            return;
          }
          if (count < 0) break;
          input.write(buffer, 0, count);
        }
      } catch (IOException ignored) {
        // Ejecting a disc or reaching the horn limit closes the input pipe.
      }
    });
    return decoder;
  }

  private static void pcmOutput(List<String> command, float volume, int maxSeconds) {
    command.addAll(List.of("-map", "0:a:0", "-vn", "-sn", "-dn"));
    if (volume != 1f) {
      String gain = "volume=" + Math.clamp(volume, 0f, 2f);
      // Keep boosted peaks in floating point until the limiter has brought them below clipping.
      if (volume > 1f) gain += ":precision=double,alimiter=limit=0.97:level=0:latency=1";
      command.addAll(List.of("-af", gain));
    }
    if (maxSeconds > 0) {
      command.add("-t");
      command.add(String.valueOf(maxSeconds));
    }
    command.addAll(List.of("-f", "s16le", "-ar", "48000", "-ac", "1", "pipe:1"));
  }

  /** Wait off the server and voice threads for 100 ms of audio, or a shorter complete clip. */
  boolean awaitReady(BooleanSupplier cancelled) throws InterruptedException {
    long deadline = System.nanoTime() + stallLimit;
    while (!cancelled.getAsBoolean() && !closed && System.nanoTime() < deadline) {
      if (ready.await(100, TimeUnit.MILLISECONDS)) {
        short[] first = queue.peek();
        return !closed && first != null && first != END;
      }
    }
    if (!closed && !cancelled.getAsBoolean()) failure = "timed out waiting for the first audio frames";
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

  String diagnostic() {
    String reason = failure != null ? failure : atEnd ? "finished" : "voice player stopped before EOF";
    return reason + ", played " + playedFrames * 20L + " ms, retry: " + (retryReason == null ? "none" : retryReason);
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
        if (now - stalledSince < stallLimit) return new short[FRAME_SAMPLES];
        failure = "no decoded audio for " + TimeUnit.NANOSECONDS.toSeconds(stallLimit) + " s";
        return null;
      }
      stalledSince = 0;
      playedFrames++;
      if (clip != null) clip.add(frame);
      return frame;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return null;
    }
  }

  private int readFrames(int alreadyQueued, long minimum) throws InterruptedException {
    byte[] buffer = new byte[FRAME_BYTES];
    var samples = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
    int count = 0;
    var process = decoder.process;
    try (InputStream input = process.getInputStream()) {
      while (!closed) {
        int bytes = input.readNBytes(buffer, 0, buffer.length);
        if (bytes == 0) break;
        // FFmpeg supplies whole little-endian samples. A partial sample means a truncated stream.
        if (bytes % Short.BYTES != 0) {
          decoder.failure = "incomplete PCM sample";
          break;
        }
        // On a short stream, let the retry supply this whole frame rather than padding the gap.
        if (bytes < FRAME_BYTES && count + 1 < minimum) break;
        if (++count <= alreadyQueued) continue;
        short[] frame = new short[FRAME_SAMPLES];
        samples.get(0, frame, 0, bytes / Short.BYTES);
        queue.put(frame);
        if (count == START_FRAMES) ready.countDown();
      }
    } catch (IOException e) {
      decoder.failure = "decoder output " + e.getClass().getSimpleName();
    }
    if (closed) return count;
    if (!process.waitFor(1, TimeUnit.SECONDS)) {
      process.destroyForcibly();
      decoder.failure = "FFmpeg exit timed out";
    } else if (decoder.failure == null) {
      if (process.exitValue() != 0) decoder.failure = "FFmpeg exit " + process.exitValue();
      else if (count == 0) decoder.failure = "FFmpeg produced no audio";
      else if (count < minimum) decoder.failure = "early EOF at " + count * 20L + " ms";
    }
    return count;
  }

  private void readLoop(DiscAudioCache.Recording recording, long minimum, Retry retry) {
    int count = 0;
    try {
      count = readFrames(0, minimum);
      if (!closed && count < minimum && retry != null) {
        // The node cannot seek. Reopen the same recording once and discard the prefix already queued.
        retryReason = decoder.failure + " (resume frame " + count + ")";
        System.getLogger(FfmpegPcmStream.class.getName()).log(System.Logger.Level.WARNING,
          "Retrying interrupted disc playback: {0}", retryReason);
        if (recording != null) {
          recording.finish(0);
          recording = null;
        }
        if (closed) return;
        decoder = retry.open();
        if (closed) {
          decoder.process.destroyForcibly();
          return;
        }
        count = readFrames(count, minimum);
      }
      failure = decoder.failure;
      successful = !closed && failure == null;
    } catch (InterruptedException e) {
      failure = "decoder interrupted";
      Thread.currentThread().interrupt();
    } catch (IOException e) {
      // HTTP status messages are constructed locally. Other exception messages might contain a URL.
      String detail = e.getMessage();
      failure = "reconnect failed: " + (detail != null && detail.startsWith("Lavalink ")
        ? detail : e.getClass().getSimpleName());
    } finally {
      if (recording != null) recording.finish(successful && !closed ? count : 0);
      ready.countDown();
      // Queue EOF after every real frame even when the buffer is full. close() interrupts a blocked put.
      try {
        if (!closed) queue.put(END);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
  }

  @Override public void close() {
    closed = true;
    reader.interrupt();
    decoder.process.destroyForcibly();
    queue.clear();
    queue.offer(END);
    ready.countDown();
  }
}
