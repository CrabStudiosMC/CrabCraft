package crabcraft.net.crabUtilities.media.audio;

import crabcraft.net.crabUtilities.media.audio.TrackResolver.ResolvedTrack;
import crabcraft.net.crabUtilities.media.file.MediaConfig.DiscCache;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;

import static crabcraft.net.crabUtilities.media.audio.FfmpegPcmStream.FRAMES_PER_SECOND;

/** Compressed, volume-independent disc audio. All file I/O runs off the tick and voice threads. */
final class DiscAudioCache {
  private static final Pattern OWNED = Pattern.compile("[0-9a-f]{64}\\.(disc|part)");
  private static final int DIGEST_BYTES = 32;
  // Matroska preserves Opus pre-skip. Raw ADTS AAC lacks the codec data its muxer requires.
  enum Container {
    MATROSKA("matroska", 0x1a45dfa3),
    NUT("nut", 0x6e75742f);

    final String format;
    final int header;

    Container(String format, int header) {
      this.format = format;
      this.header = header;
    }
  }
  private static final System.Logger LOG = System.getLogger(DiscAudioCache.class.getName());
  private final Path directory;
  private final Clock clock;
  private final LinkedHashMap<Path, Entry> entries = new LinkedHashMap<>();
  private final Set<Path> writing = new HashSet<>();
  private volatile DiscCache settings;
  private boolean indexed;
  private long usedBytes; // Includes reservations for in-flight writes.

  private record Entry(Path path, long bytes, long lastPlay) {}
  record Hit(ResolvedTrack track, Container container, InputStream audio) {}

  DiscAudioCache(Path directory, DiscCache settings, Clock clock) {
    this.directory = directory;
    this.settings = settings;
    this.clock = clock;
    maintain();
  }

  void configure(DiscCache settings) {
    this.settings = settings;
  }

  private boolean enabled() {
    return settings.enabled() && settings.maxBytes() > 0;
  }

  private static MessageDigest digest() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private Path path(TrackCache.Key key) {
    // Keep the trailing separator so existing public disc caches remain readable.
    byte[] id = (key.source() + "\0").getBytes(StandardCharsets.UTF_8);
    return directory.resolve(HexFormat.of().formatHex(digest().digest(id)) + ".disc");
  }

  synchronized void maintain() {
    if (!enabled()) return;
    try {
      if (!indexed) {
        Files.createDirectories(directory);
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return;
        var files = new ArrayList<Entry>();
        try (var paths = Files.newDirectoryStream(directory)) {
          for (Path path : paths) {
            String name = path.getFileName().toString();
            if (!OWNED.matcher(name).matches()) continue;
            var attr = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attr.isRegularFile()) continue;
            if (name.endsWith(".part")) Files.deleteIfExists(path);
            else files.add(new Entry(path, attr.size(), attr.lastModifiedTime().toMillis()));
          }
        }
        files.sort(Comparator.comparingLong(Entry::lastPlay));
        for (Entry entry : files) {
          entries.put(entry.path, entry);
          usedBytes += entry.bytes;
        }
        indexed = true;
      }
      makeRoom(0);
    } catch (IOException | java.nio.file.DirectoryIteratorException e) {
      LOG.log(System.Logger.Level.WARNING, "Could not maintain disc cache: {0}", e.getMessage());
    }
  }

  /** The oldest completed files leave first. A pending write never displaces another pending write. */
  private boolean makeRoom(long bytes) throws IOException {
    long limit = settings.maxBytes() - bytes;
    long cutoff = clock.millis() - Duration.ofDays(settings.expireDays()).toMillis();
    var oldest = entries.values().iterator();
    while (oldest.hasNext()) {
      Entry entry = oldest.next();
      if (entry.lastPlay > cutoff && usedBytes <= limit) break;
      Files.deleteIfExists(entry.path);
      usedBytes -= entry.bytes;
      oldest.remove();
    }
    return usedBytes <= limit;
  }

  private synchronized Entry find(Path path) throws IOException {
    if (!indexed) maintain();
    makeRoom(0);
    return entries.get(path);
  }

  private synchronized void touch(Entry entry) throws IOException {
    if (entries.get(entry.path) != entry) return;
    long now = clock.millis();
    Files.getFileAttributeView(entry.path, BasicFileAttributeView.class, LinkOption.NOFOLLOW_LINKS)
      .setTimes(FileTime.fromMillis(now), null, null);
    entries.remove(entry.path);
    entries.put(entry.path, new Entry(entry.path, entry.bytes, now));
  }

  synchronized void invalidate(TrackCache.Key key) {
    Path path = path(key);
    Entry entry = entries.get(path);
    if (entry == null) return;
    try {
      Files.deleteIfExists(path);
      usedBytes -= entry.bytes;
      entries.remove(path);
    } catch (IOException e) {
      LOG.log(System.Logger.Level.WARNING, "Could not remove invalid disc cache entry: {0}", e.getMessage());
    }
  }

  /** Verify the complete file before handing a single frame to a listener. Reuse the open descriptor. */
  Hit read(TrackCache.Key key) {
    if (!enabled()) return null;
    Path path = path(key);
    FileChannel channel = null;
    Entry entry = null;
    try {
      entry = find(path);
      if (entry == null) return null;
      channel = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
      if (channel.size() != entry.bytes) throw new IOException("size changed");
      var input = new DataInputStream(Channels.newInputStream(channel));
      byte[] expected = input.readNBytes(DIGEST_BYTES);
      var hash = digest();
      new DigestInputStream(input, hash).transferTo(OutputStream.nullOutputStream());
      if (!MessageDigest.isEqual(expected, hash.digest())) throw new IOException("checksum mismatch");
      channel.position(DIGEST_BYTES);
      int seconds = input.readInt();
      String title = input.readUTF();
      long offset = channel.position();
      int signature = input.readInt();
      Container container = signature == Container.NUT.header ? Container.NUT : Container.MATROSKA;
      if (seconds <= 0 || signature != container.header) throw new IOException("invalid audio");
      if (seconds > settings.maxSeconds() || !enabled()) return null;
      channel.position(offset);
      touch(entry);
      channel = null; // The decoder owns the open input now.
      return new Hit(new ResolvedTrack(key.source(), title, seconds), container, input);
    } catch (IOException e) {
      synchronized (this) {
        if (entry != null && entries.get(path) == entry) invalidate(key);
      }
      return null;
    } finally {
      if (channel != null) try { channel.close(); } catch (IOException ignored) {}
    }
  }

  synchronized Recording begin(TrackCache.Key key, ResolvedTrack track) {
    Integer seconds = track.durationSeconds();
    if (!enabled() || seconds == null || seconds < 1 || seconds > settings.maxSeconds()) return null;
    if (!indexed) maintain();
    Path path = path(key);
    if (!indexed || entries.containsKey(path) || !writing.add(path)) return null;
    return new Recording(path, seconds, track.title());
  }

  /** FFmpeg supplies the compressed stream on a separate pipe during normal playback. */
  final class Recording {
    private Container container = Container.MATROSKA;
    private final Path target;
    private final Path temporary;
    private final int seconds;
    private final String title;
    private final CompletableFuture<Integer> decoded = new CompletableFuture<>();
    private Thread writer;
    private long reserved;

    private Recording(Path target, int seconds, String title) {
      this.target = target;
      this.temporary = target.resolveSibling(target.getFileName().toString().replace(".disc", ".part"));
      this.seconds = seconds;
      this.title = title.contains("://") ? "Music disc" : title.substring(0, Math.min(256, title.length()));
    }

    String selectFormat(BufferedInputStream audio) throws IOException {
      audio.mark(2);
      int first = audio.read();
      int second = audio.read();
      audio.reset();
      // ADTS has a 12-bit sync word and zero layer bits, unlike MPEG audio.
      if (first == 0xff && (second & 0xf6) == 0xf0) container = Container.NUT;
      return container.format;
    }

    void start(InputStream input) {
      writer = Thread.ofVirtual().name("CD-disc-cache").start(() -> {
        boolean staged = false;
        try (input) {
          try {
            staged = stage(input);
          } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "Disc cache write failed: {0}", e.getMessage());
          }
          // A full disk, reload or overlong track must never block the decoder's other pipe.
          if (!staged) input.transferTo(OutputStream.nullOutputStream());
        } catch (IOException ignored) {
          staged = false;
        } finally {
          publish(staged ? decoded.join() : 0);
        }
      });
    }

    void finish(int frames) {
      decoded.complete(frames);
      if (writer == null) {
        // Process creation failed before the writer could start.
        synchronized (DiscAudioCache.this) { writing.remove(target); }
      } else {
        try {
          // Publish before an empty-chest playlist immediately requests the same disc again.
          writer.join(Duration.ofSeconds(1));
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
        }
      }
    }

    private boolean reserve(int count) throws IOException {
      synchronized (DiscAudioCache.this) {
        // Bound unexpectedly large or endless streams even when the provider misreports duration.
        long budget = Math.min(settings.maxBytes(), (seconds + 1L) * 128 * 1024);
        if (!enabled() || seconds > settings.maxSeconds() || reserved + count > budget
            || !makeRoom(count)) return false;
        usedBytes += count;
        reserved += count;
        return true;
      }
    }

    private boolean stage(InputStream input) throws IOException {
      byte[] signature = input.readNBytes(Integer.BYTES);
      if (signature.length != Integer.BYTES || ByteBuffer.wrap(signature).getInt() != container.header) return false;
      var header = new ByteArrayOutputStream();
      var metadata = new DataOutputStream(header);
      metadata.writeInt(seconds);
      metadata.writeUTF(title);
      metadata.write(signature);
      if (!reserve(DIGEST_BYTES + header.size())) return false;
      try (var file = FileChannel.open(temporary, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
        // One atomic file: checksum, duration, display title and the compressed audio stream.
        var hash = digest();
        var output = new DigestOutputStream(Channels.newOutputStream(file), hash);
        file.position(DIGEST_BYTES);
        header.writeTo(output);
        byte[] buffer = new byte[32 * 1024];
        for (int count; (count = input.read(buffer)) != -1; ) {
          if (!reserve(count)) return false;
          output.write(buffer, 0, count);
        }
        file.position(0);
        output.on(false);
        output.write(hash.digest());
        return reserved > DIGEST_BYTES + header.size();
      }
    }

    private void publish(int frames) {
      synchronized (DiscAudioCache.this) {
        writing.remove(target);
        try {
          // Keep potentially incomplete recordings out of the cache without failing playback.
          if (enabled() && frames >= seconds * FRAMES_PER_SECOND - 5
              && frames <= settings.maxSeconds() * FRAMES_PER_SECOND && makeRoom(0)) {
            long now = clock.millis();
            Files.setLastModifiedTime(temporary, FileTime.fromMillis(now));
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
            entries.put(target, new Entry(target, reserved, now));
            return;
          }
        } catch (IOException e) {
          LOG.log(System.Logger.Level.WARNING, "Could not publish disc cache entry: {0}", e.getMessage());
        }
        usedBytes -= reserved;
        try { Files.deleteIfExists(temporary); } catch (IOException ignored) {}
      }
    }
  }
}
