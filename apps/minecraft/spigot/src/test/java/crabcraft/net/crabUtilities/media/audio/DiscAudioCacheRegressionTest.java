package crabcraft.net.crabUtilities.media.audio;

import com.sun.net.httpserver.HttpServer;
import crabcraft.net.crabUtilities.media.audio.TrackCache.Key;
import crabcraft.net.crabUtilities.media.audio.TrackResolver.ResolvedTrack;
import crabcraft.net.crabUtilities.media.file.MediaConfig.DiscCache;
import crabcraft.net.crabUtilities.media.file.MediaConfig.Providers;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public final class DiscAudioCacheRegressionTest {
  private static final Clock NOW = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
  private static final DiscCache DEFAULT = new DiscCache(true, 2048L << 20, 14, 900);
  private static final Key FIRST = new Key("https://youtu.be/abcdefghijk?si=link");
  private static final Key SECOND = new Key("https://soundcloud.com/artist/track");
  private static final Key THIRD = new Key("https://soundcloud.com/artist/another");
  private static final ResolvedTrack TRACK = new ResolvedTrack("https://cdn.example.org/?signed=secret", "Test", 1);
  private static final byte[] PAYLOAD = {0x1a, 0x45, (byte) 0xdf, (byte) 0xa3, 1, 2, 3, 4};

  public static void main(String[] args) throws Exception {
    var root = Files.createTempDirectory("disc-cache-test");
    try {
      verifyRestart(root.resolve("restart"));
      verifyBounds(root.resolve("bounds"));
      verifyFailures(root.resolve("failures"));
      verifyPlayback(root);
    } finally {
      try (var paths = Files.walk(root)) {
        for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
      }
    }
  }

  private static void verifyRestart(Path dir) throws Exception {
    var cache = new DiscAudioCache(dir, DEFAULT, NOW);
    store(cache, FIRST);
    Path file;
    try (var files = Files.list(dir)) {
      file = files.findFirst().orElseThrow();
    }
    check(file.getFileName().toString().matches("[a-f0-9]{64}\\.disc"), "source leaked through the filename");
    String stored = new String(Files.readAllBytes(file), java.nio.charset.StandardCharsets.ISO_8859_1);
    check(!stored.contains("secret") && !stored.contains("cookies") && !stored.contains("youtu.be"),
      "source or signed URL persisted");
    var orphan = Files.writeString(dir.resolve("a".repeat(64) + ".part"), "unfinished");
    var other = Files.writeString(dir.resolve("operator.part"), "unrelated");
    var later = new DiscAudioCache(dir, DEFAULT, Clock.offset(NOW, Duration.ofDays(10)));
    check(!Files.exists(orphan) && Files.exists(other), "unsafe temporary file cleanup");
    var equivalent = new Key("https://www.youtube.com/watch?v=abcdefghijk");
    check(hit(later, equivalent), "equivalent YouTube URL missed after restart");
    check(!hit(later, SECOND), "different providers shared cached audio");
    check(!hit(later, new Key(equivalent.source() + "&t=60")), "timestamp lost");
    var recent = new DiscAudioCache(dir, DEFAULT, Clock.offset(NOW, Duration.ofDays(20)));
    check(hit(recent, FIRST), "expiry ignored last playback");
    var expired = new DiscAudioCache(dir, DEFAULT, Clock.offset(NOW, Duration.ofDays(34)));
    check(!hit(expired, FIRST) && !Files.exists(file), "idle file did not expire");
  }

  private static void verifyBounds(Path dir) throws Exception {
    var cache = new DiscAudioCache(dir, DEFAULT, NOW);
    store(cache, FIRST);
    long bytes;
    try (var files = Files.list(dir)) {
      bytes = Files.size(files.findFirst().orElseThrow());
    }
    cache.configure(new DiscCache(true, 2 * bytes, 2, 60));
    store(cache, SECOND);
    check(hit(cache, FIRST), "first track lost");
    store(cache, THIRD);
    check(hit(cache, FIRST) && hit(cache, THIRD) && !hit(cache, SECOND), "wrong LRU eviction");
    cache.configure(new DiscCache(true, bytes, 2, 60));
    cache.maintain();
    check(!hit(cache, FIRST) && hit(cache, THIRD), "smaller budget ignored on reload");
    cache.configure(new DiscCache(false, bytes, 2, 60));
    check(!hit(cache, THIRD) && cache.begin(FIRST, TRACK) == null, "disabled cache still used");
    cache.configure(new DiscCache(true, bytes - 1, 2, 60));
    cache.maintain();
    store(cache, FIRST);
    check(!hit(cache, FIRST), "oversize file retained");
    check(cache.begin(FIRST, new ResolvedTrack("stream", "live", null)) == null, "unbounded source cached");
    check(cache.begin(FIRST, new ResolvedTrack("stream", "long", 61)) == null, "duration cap missed");
    try (var files = Files.list(dir)) {
      check(files.findAny().isEmpty(), "cache budget left temporary files behind");
    }
  }

  private static void verifyFailures(Path dir) throws Exception {
    var cache = new DiscAudioCache(dir, DEFAULT, NOW);
    for (int frames : new int[]{0, 12, 45001}) {
      var recording = cache.begin(FIRST, TRACK);
      check(recording != null && cache.begin(FIRST, TRACK) == null, "duplicate writers");
      recording.start(new ByteArrayInputStream(PAYLOAD));
      check(!hit(cache, FIRST), "partial data was visible");
      recording.finish(frames);
      check(!hit(cache, FIRST), "aborted, incomplete or overlong stream published");
    }
    var capture = cache.begin(FIRST, TRACK);
    capture.start(new ByteArrayInputStream(PAYLOAD));
    cache.configure(new DiscCache(false, 1 << 20, 14, 900));
    capture.finish(50);
    cache.configure(DEFAULT);
    check(!hit(cache, FIRST), "disabled writer published after reload");
    store(cache, FIRST);
    Path file;
    try (var files = Files.list(dir)) {
      file = files.findFirst().orElseThrow();
    }
    var content = Files.readAllBytes(file);
    content[content.length - 1] ^= 1;
    Files.write(file, content);
    check(!hit(cache, FIRST) && !Files.exists(file), "corrupt entry was not discarded");
    store(cache, FIRST);
    check(hit(cache, FIRST), "failed write poisoned later playback");
  }

  private static void store(DiscAudioCache cache, Key key) {
    var recording = cache.begin(key, TRACK);
    check(recording != null, "could not begin recording");
    recording.start(new ByteArrayInputStream(PAYLOAD));
    recording.finish(50);
  }

  private static boolean hit(DiscAudioCache cache, Key key) throws Exception {
    var hit = cache.read(key);
    if (hit == null) return false;
    try (var audio = hit.audio()) {
      check(hit.track().title().equals("Test") && Arrays.equals(audio.readAllBytes(), PAYLOAD),
        "track or audio changed");
    }
    return true;
  }

  private static void check(boolean condition, String error) {
    if (!condition) throw new AssertionError(error);
  }

  /** The only external input to this test is a local FFmpeg executable. */
  private static void verifyPlayback(Path root) throws Exception {
    String ffmpeg = System.getenv("CRABCRAFT_TEST_FFMPEG");
    if (ffmpeg == null || !root.getFileSystem().supportedFileAttributeViews().contains("posix")) return;
    verifyCodec(root, ffmpeg, "libopus", "opus", "ogg");
    verifyCodec(root, ffmpeg, "aac", "mp4a.40.2", "adts");
    verifyCodec(root, ffmpeg, "aac", "mp4a.40.2", "nut");
    verifyCodec(root, ffmpeg, "libmp3lame", "mp3", "mp3");
  }

  private static void verifyCodec(Path root, String ffmpeg, String encoder, String codec, String format)
      throws Exception {
    var synthetic = MediaProcess.run(List.of(ffmpeg, "-loglevel", "error", "-nostdin", "-f", "lavfi",
      "-i", "anoisesrc=color=pink:amplitude=0.3:duration=2:seed=2468", "-c:a", encoder,
      "-b:a", "64k", "-f", format, "pipe:1"), 10);
    byte[] sound = synthetic.output();
    check(synthetic.exitCode() == 0 && sound.length > 0, "failed to generate synthetic " + codec);
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    var requests = new AtomicInteger();
    server.createContext("/crab/stream", exchange -> {
      try (exchange) {
        requests.incrementAndGet();
        exchange.getResponseHeaders().set("Content-Type", "application/octet-stream");
        exchange.sendResponseHeaders(200, sound.length);
        exchange.getResponseBody().write(sound);
      }
    });
    String endpoint = "http://127.0.0.1:" + server.getAddress().getPort();
    String id = java.util.UUID.randomUUID().toString();
    String source = "https://soundcloud.com/" + id + "/" + id;
    var dir = root.resolve(format);
    var settings = new Providers("", endpoint, java.util.UUID.randomUUID().toString());
    server.createContext("/v4/loadtracks", exchange -> {
      try (exchange) {
        byte[] metadata = """
          {"loadType":"track","data":{"info":{"sourceName":"soundcloud","title":"%s","length":2000,"isStream":false}}}
          """.formatted(id).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, metadata.length);
        exchange.getResponseBody().write(metadata);
      }
    });
    List<short[]> first;
    server.start();
    try {
      var pipeline = new AudioPipeline(ffmpeg, settings);
      var cache = new DiscAudioCache(dir, DEFAULT, NOW);
      first = play(pipeline, source, 1f, cache);
      check(requests.get() == 1, "first playback fetched the same audio twice");
      try (var files = Files.list(dir)) {
        Path file = files.filter(p -> p.toString().endsWith(".disc")).findFirst().orElseThrow();
        check(Files.size(file) < sound.length * 2L, "cache stored uncompressed audio");
      }
    } finally {
      server.stop(0);
    }
    // Neither the resolver nor the original source is available after a restart.
    {
      var offline = new AudioPipeline(ffmpeg, settings);
      var cache = new DiscAudioCache(dir, DEFAULT, NOW);
      var replay = play(offline, source, 1f, cache);
      var quiet = play(offline, source, 0.5f, cache);
      check(first.size() == replay.size() && replay.size() == quiet.size(), "duration changed on replay");
      long peak = 0;
      for (int i = 0; i < first.size(); i++) {
        check(Arrays.equals(first.get(i), replay.get(i)), "cached " + codec + " audio changed");
        for (int j = 0; j < 960; j++) {
          peak = Math.max(peak, Math.abs(replay.get(i)[j]));
          check(Math.abs(replay.get(i)[j] - 2 * quiet.get(i)[j]) <= 2, "cached volume leaked across discs");
        }
      }
      check(peak > 100, "fixture was silent");
    }
    System.out.println("Verified single fetch, offline replay and independent volume for " + codec + " in " + format);
  }

  private static List<short[]> play(AudioPipeline pipeline, String source, float volume, DiscAudioCache cache)
      throws IOException, InterruptedException {
    try (var stream = pipeline.openDisc(source, volume, cache, () -> false)) {
      check(stream != null && stream.track().title().equals(source.substring(source.lastIndexOf('/') + 1)), "missing track or title");
      var clip = stream.pcm().readClip(105);
      // AAC and MP3 include a few frames of encoder padding in both streams.
      check(clip.size() >= 100 && clip.size() <= 103, "unexpected two-second clip size: " + clip.size());
      return clip;
    }
  }
}
