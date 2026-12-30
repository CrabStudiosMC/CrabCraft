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
  private static final long STALL_NANOS = TimeUnit.SECONDS.toNanos(15);
  private static final short[] END = new short[0];

  private interface Retry {
    Process open() throws IOException;
  }

  private volatile Process process;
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

  // Lavalink durations are rounded down to seconds. Allow another 100 ms for codec padding.
  static long minimumFrames(int seconds) {
    return (long) seconds * FRAMES_PER_SECOND - 5;
  }

  private FfmpegPcmStream(Process process, DiscAudioCache.Recording recording, long minimum, Retry retry) {
    this.process = process;
    if (recording != null) recording.start(process.getErrorStream());
    reader = Thread.ofVirtual().name("CD-ffmpeg-reader").start(() -> readLoop(recording, minimum, retry));
  }

  static FfmpegPcmStream stream(String path, ResolvedTrack track, float volume,
                                int maxSeconds, DiscAudioCache.Recording recording, boolean disc) throws IOException {
    Integer seconds = disc ? track.durationSeconds() : null;
    var decoder = decode(path, track, volume, maxSeconds, recording);
    return new FfmpegPcmStream(decoder, recording, seconds == null ? 0 : minimumFrames(seconds),
      seconds == null ? null : () -> decode(path, track, volume, 0, null));
  }

  private static Process decode(String path, ResolvedTrack track, float volume,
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

  private static Process pipe(ProcessBuilder builder, InputStream audio) throws IOException {
    Process decoder;
    try {
      decoder = builder.start();
    } catch (IOException | RuntimeException e) {
      audio.close();
      throw e;
    }
    Thread.ofVirtual().name("CD-ffmpeg-input").start(() -> {
      try (audio; var input = decoder.getOutputStream()) {
        byte[] buffer = new byte[16 * 1024];
        while (decoder.isAlive()) {
          int count;
          try {
            count = audio.read(buffer);
          } catch (IOException e) {
            // A dropped source must not look like a complete clip when FFmpeg sees EOF.
            decoder.destroyForcibly();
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

  private int readFrames(int alreadyQueued) throws IOException, InterruptedException {
    byte[] buffer = new byte[FRAME_BYTES];
    var samples = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
    int count = 0;
    try (InputStream input = process.getInputStream()) {
      while (!closed) {
        int bytes = input.readNBytes(buffer, 0, buffer.length);
        if (bytes == 0) break;
        // FFmpeg supplies whole little-endian samples. A partial sample means a truncated stream.
        if (bytes % Short.BYTES != 0) throw new IOException("Incomplete PCM sample");
        if (++count <= alreadyQueued) continue;
        short[] frame = new short[FRAME_SAMPLES];
        samples.get(0, frame, 0, bytes / Short.BYTES);
        queue.put(frame);
        if (count == START_FRAMES) ready.countDown();
      }
    }
    return count;
  }

  private void readLoop(DiscAudioCache.Recording recording, long minimum, Retry retry) {
    int count = 0;
    try {
      count = readFrames(0);
      if (!closed && count > 0 && count < minimum && retry != null) {
        // The node cannot seek. Reopen the same recording once and discard the prefix already queued.
        if (!process.waitFor(1, TimeUnit.SECONDS)) process.destroyForcibly();
        if (recording != null) {
          recording.finish(0);
          recording = null;
        }
        if (closed) return;
        process = retry.open();
        if (closed) {
          process.destroyForcibly();
          return;
        }
        count = readFrames(count);
      }
      successful = count > 0 && count >= minimum && !closed
        && process.waitFor(1, TimeUnit.SECONDS) && process.exitValue() == 0;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (IOException ignored) {
      // Cancellation or a failed retry leaves the stream incomplete.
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
    process.destroyForcibly();
    queue.clear();
    queue.offer(END);
    ready.countDown();
  }
}
