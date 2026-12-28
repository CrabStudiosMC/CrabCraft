package crabcraft.net.crabUtilities.media.audio;

import crabcraft.net.crabUtilities.media.MediaFeature;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Supplier;

import static crabcraft.net.crabUtilities.media.audio.FfmpegPcmStream.FRAME_BYTES;
import static crabcraft.net.crabUtilities.media.audio.FfmpegPcmStream.FRAME_SAMPLES;
import static crabcraft.net.crabUtilities.media.audio.FfmpegPcmStream.FRAMES_PER_SECOND;

/** Bounded disk cache of complete 48 kHz mono horn clips, evicted by last playback time. */
final class HornAudioCache {
  // Longer custom horns can still stream without retaining the entire clip in memory.
  static final int MAX_CACHE_SECONDS = 60;
  private final File dir;
  private volatile int maxFiles;

  HornAudioCache(File dir, int maxFiles) {
    this.dir = dir;
    this.maxFiles = maxFiles;
    if (!dir.isDirectory() && !dir.mkdirs()) {
      MediaFeature.warn("Could not create horn cache directory {}", dir.getAbsolutePath());
    }
  }

  void setMaxFiles(int maxFiles) {
    this.maxFiles = maxFiles;
  }

  record Key(String source, float volume, int seconds) {
    String fileName() {
      try {
        String key = source + "|" + Float.toHexString(volume) + "|" + seconds;
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest) + ".pcm";
      } catch (NoSuchAlgorithmException e) {
        throw new IllegalStateException(e);
      }
    }

    int maxFrames() {
      return seconds * FRAMES_PER_SECOND;
    }
  }

  boolean enabled(int seconds) {
    return maxFiles > 0 && seconds > 0 && seconds <= MAX_CACHE_SECONDS;
  }

  boolean has(Key key) {
    return enabled(key.seconds()) && validSize(new File(dir, key.fileName()), key) > 0;
  }

  private static int validSize(File file, Key key) {
    long bytes = file.length();
    if (bytes <= 0 || bytes % FRAME_BYTES != 0 || bytes > key.maxFrames() * FRAME_BYTES || !file.isFile()) return 0;
    return (int) bytes;
  }

  /** Read off-thread. Expand just the current frame on each voice callback. */
  Supplier<short[]> read(Key key) {
    if (!enabled(key.seconds())) return null;
    File file = new File(dir, key.fileName());
    int size = validSize(file, key);
    if (size == 0) return null;
    try (var input = Files.newInputStream(file.toPath())) {
      byte[] bytes = new byte[size];
      if (input.readNBytes(bytes, 0, size) != size || input.read() != -1) return null;
      var samples = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
      if (!file.setLastModified(System.currentTimeMillis())) {
        MediaFeature.debug("Could not touch horn cache {}", file.getName());
      }
      return () -> {
        if (!samples.hasRemaining()) return null;
        short[] frame = new short[FRAME_SAMPLES];
        samples.get(frame);
        return frame;
      };
    } catch (IOException e) {
      MediaFeature.warn("Failed reading horn cache {}: {}", file.getName(), e.getMessage());
      return null;
    }
  }

  synchronized void write(Key key, List<short[]> frames) {
    if (!enabled(key.seconds()) || frames.isEmpty() || frames.size() > key.maxFrames()) return;
    var file = dir.toPath().resolve(key.fileName());
    var tmp = file.resolveSibling(file.getFileName() + ".tmp");
    try {
      try (var out = new BufferedOutputStream(Files.newOutputStream(tmp))) {
        byte[] buffer = new byte[FRAME_BYTES];
        var samples = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        for (short[] frame : frames) {
          samples.put(0, frame);
          out.write(buffer);
        }
      }
      try {
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
      } catch (AtomicMoveNotSupportedException e) {
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
      }
      evict();
    } catch (IOException e) {
      MediaFeature.warn("Failed writing horn cache: {}", e.getMessage());
      try { Files.deleteIfExists(tmp); } catch (IOException ignored) {}
    }
  }

  private void evict() {
    File[] files = dir.listFiles((d, n) -> n.endsWith(".pcm"));
    int limit = maxFiles;
    if (files == null || files.length <= limit) return;
    Arrays.sort(files, Comparator.comparingLong(File::lastModified));
    for (int i = 0; i < files.length - limit; i++) {
      if (!files[i].delete()) MediaFeature.debug("Could not evict horn cache {}", files[i].getName());
    }
  }
}
