package crabcraft.net.crabUtilities.media.audio;

import crabcraft.net.crabUtilities.media.file.MediaConfig;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;

public final class MediaPlaybackRegressionTest {
  public static void main(String[] args) throws Exception {
    verifyCache();
    verifyBoundedProcesses();
    verifyFrames();
    verifyCacheFiles();
    verifyLocalPlayback();
  }

  private static void verifyCache() {
    var key = new DiscAudioCache.Key("https://youtu.be/abcdefghijk?si=test", "");
    check(key.equals(new DiscAudioCache.Key("https://www.youtube.com/watch?v=abcdefghijk", "")),
      "share links do not reuse the same disc cache entry");
    check(TrackResolver.providerHost("youtu.be").equals(TrackResolver.providerHost("www.youtube.com"))
        && !TrackResolver.providerHost("notyoutube.com").equals("youtube.com"), "provider cooldown scope");
    check(!key.equals(new DiscAudioCache.Key(key.source(), "other-account")), "cookie scopes mixed");
    check(!key.equals(new DiscAudioCache.Key(key.source() + "&t=60", "")), "timestamp discarded");
    check(!key.equals(new DiscAudioCache.Key("https://example.org/?next=" + key.source(), "")),
      "unrelated host shared a YouTube cache entry");
  }

  private static void verifyBoundedProcesses() throws Exception {
    var result = MediaProcess.run(fixture("pipes"), 10);
    check(result.exitCode() == 0 && result.output().length == MediaProcess.MAX_OUTPUT_BYTES + 1
        && result.error().length() == 4096, "large subprocess pipes were blocked or unbounded");
    String denied = "HTTP Error 403: Forbidden https://host/?secret=token";
    String audio = TrackResolver.failureMessage(denied, true);
    check(audio.contains("audio request") && audio.contains("403") && !audio.contains("secret"),
      "missing or unsafe audio failure diagnostic");
    check(TrackResolver.failureMessage(denied, false).contains("metadata request"), "lookup failure mislabelled");
    check(TrackResolver.failureMessage("Tunnel connection failed: 403 Forbidden", true).contains("proxy"),
      "proxy rejection mislabelled");
    check(!TrackResolver.failureMessage("video ID abc403xyz", true).contains("403"), "video ID read as HTTP status");
    try {
      MediaProcess.run(fixture("stall"), 1);
      throw new AssertionError("stalled process escaped the deadline");
    } catch (IOException expected) {
      check(expected.getMessage().contains("timed out"), "unexpected process error");
    }
  }

  private static void verifyFrames() throws Exception {
    try (var empty = decoder("empty")) {
      check(!empty.awaitReady(() -> false), "announced playback before any frames arrived");
    }
    try (var pending = decoder("stall")) {
      check(!pending.awaitReady(() -> true), "cancelled stream reported ready");
    }
    try (var shortClip = decoder("short")) {
      check(shortClip.awaitReady(() -> false), "short clip rejected by startup buffer");
      var supplier = shortClip.frames();
      short[] frame = supplier.get();
      check(frame.length == 960 && frame[0] == -1234 && frame[1] == 0, "partial frame padding or byte order");
      check(supplier.get() == null, "partial frame did not terminate");
    }
    var capture = new AtomicReference<List<short[]>>();
    var producer = new ProcessBuilder(fixture("full")).start();
    try (var stream = new FfmpegPcmStream(producer)) {
      check(stream.awaitReady(() -> false), "initial buffer failed");
      // The fixture fits exactly in the queue. Don't race JVM shutdown with the 20 ms underrun clock.
      check(producer.waitFor(10, TimeUnit.SECONDS) && producer.exitValue() == 0, "fixture did not fill queue");
      var frames = stream.recording(50, capture::set);
      for (short i = 0; i < 50; i++) check(frames.get()[0] == i, "frame reordered or dropped at " + i);
      check(frames.get() == null && stream.endedCleanly(), "full queue lost EOF");
      check(capture.get() != null && capture.get().size() == 50, "played frames not reused for the cache");
    }
    try (var stream = decoder("full")) {
      check(stream.awaitReady(() -> false), "prewarm failed to start");
      var clip = stream.readClip(50);
      check(clip.size() == 50 && clip.getLast()[0] == 49, "prewarm dropped frames");
    }
    try (var stream = decoder("full")) {
      check(stream.readClip(49).isEmpty(), "overlong clip escaped cache duration limit");
    }
    try (var failed = decoder("failed")) {
      check(failed.awaitReady(() -> false), "fixture did not produce its partial data");
      var frames = failed.recording(50, clip -> { throw new AssertionError("failed decoder was cached"); });
      while (frames.get() != null) {}
      check(!failed.endedCleanly(), "nonzero FFmpeg exit treated as a clean end");
    }
    try (var stalled = decoder("starved")) {
      check(stalled.awaitReady(() -> false), "failed to prebuffer");
      var frames = stalled.frames();
      for (int i = 0; i < 5; i++) check(frames.get() != null, "lost initial data");
      long start = System.nanoTime();
      check(Arrays.equals(frames.get(), new short[960]), "brief underrun ended playback");
      check(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(1), "voice callback stalled for a second");
      stalled.close();
      check(frames.get() == null, "closed supplier returned more audio");
    }
  }

  private static void verifyCacheFiles() throws Exception {
    var dir = Files.createTempDirectory("crab-horns");
    try {
      var cache = new HornAudioCache(dir.toFile(), 1);
      var key = new HornAudioCache.Key("clip", 0.75f, 7);
      short[] first = new short[960];
      first[0] = Short.MIN_VALUE;
      first[959] = Short.MAX_VALUE;
      cache.write(key, List.of(first));
      var hit = cache.read(key);
      check(hit != null && Arrays.equals(first, hit.get()) && hit.get() == null, "PCM cache round trip");
      var shorter = new HornAudioCache.Key("clip", 0.75f, 3);
      check(!cache.has(shorter), "clip duration change reused previous audio");
      Files.setLastModifiedTime(dir.resolve(key.fileName()), java.nio.file.attribute.FileTime.fromMillis(1000));
      cache.write(shorter, List.of(first));
      check(!cache.has(key) && cache.has(shorter), "LRU did not bound the cache");
      Files.write(dir.resolve(shorter.fileName()), new byte[1921]);
      check(cache.read(shorter) == null, "truncated cache entry played");
      cache.setMaxFiles(0);
      check(!cache.enabled(7), "size zero still caches clips");
      cache.setMaxFiles(1);
      check(!cache.enabled(61), "overlong clips kept in memory");
    } finally {
      try (var files = Files.list(dir)) {
        for (var file : files.toList()) Files.deleteIfExists(file);
      }
      Files.deleteIfExists(dir);
    }
  }

  /** Optional integration test. The only fixture is generated PCM served over loopback. */
  private static void verifyLocalPlayback() throws Exception {
    String ffmpeg = System.getenv("CRABCRAFT_TEST_FFMPEG");
    if (ffmpeg == null) return;
    String ytDlpPath = System.getenv("CRABCRAFT_TEST_YTDLP");
    Path temp = Files.createTempDirectory(Path.of("."), "crab-extraction");
    var extractor = ytDlpPath == null ? null : new BinaryProvisioner.Extractor(ytDlpPath, temp);
    var server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
    byte[] wav = wav();
    var requests = new AtomicInteger();
    server.createContext("/", exchange -> {
      try (exchange) {
        requests.incrementAndGet();
        exchange.getResponseHeaders().set("Content-Type", "audio/wav");
        exchange.getResponseHeaders().set("Content-Length", Integer.toString(wav.length));
        if (exchange.getRequestMethod().equals("HEAD")) {
          exchange.sendResponseHeaders(200, -1);
        } else {
          exchange.sendResponseHeaders(200, wav.length);
          exchange.getResponseBody().write(wav);
        }
      }
    });
    var limitedRequests = new AtomicInteger();
    server.createContext("/limited", exchange -> {
      try (exchange) {
        limitedRequests.incrementAndGet();
        exchange.sendResponseHeaders(429, -1);
      }
    });
    server.start();
    String url = "http://127.0.0.1:" + server.getAddress().getPort();
    var settings = new MediaConfig.Providers("", "", "", "");
    try (var pipeline = new AudioPipeline(ffmpeg, extractor,
        MediaDestinationPolicy.forTrustedLofiConfiguration(), settings)) {
      try (var audio = pipeline.open(url + "/clip.wav", 1f, 1, () -> false)) {
        check(audio != null, "direct file could not start");
        var frames = audio.pcm().frames();
        int count = 0;
        while (frames.get() != null) count++;
        check(count == 50, "one-second FFmpeg clip yielded " + count + " frames");
      }
      check(requests.get() == 1, "direct audio made redundant network requests");
      if (extractor != null) {
        try (var audio = pipeline.open(url + "/source", 0.5f, 1, () -> false)) {
          check(audio != null && audio.pcm().frames().get()[0] == 500, "yt-dlp → FFmpeg volume or playback failed");
        }
        try (var audio = pipeline.open(url + "/source", 1f, 0, () -> false)) {
          check(audio != null && audio.pcm().frames().get()[0] == 1000, "CrabFM metadata playback failed");
        }
        var trusted = MediaDestinationPolicy.forTrustedLofiConfiguration();
        try (var proxy = new MediaPolicyProxy(trusted, "")) {
          var failure = new AtomicReference<String>();
          var resolver = new TrackResolver(extractor, trusted, proxy, settings, (host, reason) -> failure.set(reason));
          check(resolver.resolve(url + "/limited/one") == null && failure.get().contains("rate limit"),
            "HTTP 429 did not pause the provider");
          check(resolver.resolve(url + "/limited/two") == null && limitedRequests.get() == 1,
            "a different URL retried a rate-limited provider");
          check(resolver.resolve(url + "/another.wav") != null, "provider rate limit blocked direct playback");
        }
        System.out.println("Verified local yt-dlp extraction, HTTP 429 cooldown, direct streams and FFmpeg decoding.");
      }
    } finally {
      server.stop(0);
      // Cancellation is asynchronous so a jukebox eject never stalls the server thread.
      for (int i = 0; i < 80; i++) {
        try (var files = Files.list(temp)) {
          if (files.findAny().isEmpty()) break;
        }
        Thread.sleep(50);
      }
      Files.deleteIfExists(temp);
    }
  }

  private static byte[] wav() {
    int bytes = 2 * 48_000 * 2;
    var buffer = ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN);
    buffer.put("RIFF".getBytes()).putInt(bytes + 36).put("WAVEfmt ".getBytes()).putInt(16)
      .putShort((short) 1).putShort((short) 1).putInt(48_000).putInt(96_000)
      .putShort((short) 2).putShort((short) 16).put("data".getBytes()).putInt(bytes);
    while (buffer.hasRemaining()) buffer.putShort((short) 1000);
    return buffer.array();
  }

  private static FfmpegPcmStream decoder(String mode) throws Exception {
    return new FfmpegPcmStream(new ProcessBuilder(fixture(mode)).start());
  }

  private static List<String> fixture(String mode) throws Exception {
    return List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
      Path.of(Fixture.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString(),
      Fixture.class.getName(), mode);
  }

  public static final class Fixture {
    public static void main(String[] args) throws Exception {
      String mode = args[0];
      switch (mode) {
        case "pipes" -> {
          System.err.print("x".repeat(512 * 1024));
          System.out.write(new byte[512 * 1024]);
        }
        case "stall" -> Thread.sleep(30_000);
        case "short" -> System.out.write(new byte[]{0x2e, (byte) 0xfb});
        case "empty" -> { }
        default -> {
          for (short i = 0; i < (mode.equals("full") ? 50 : 5); i++) {
            System.out.write(ByteBuffer.allocate(1920).order(ByteOrder.LITTLE_ENDIAN).putShort(i).array());
          }
          System.out.flush();
          if (mode.equals("failed")) System.exit(1);
          if (mode.equals("starved")) Thread.sleep(30_000);
        }
      }
      System.out.flush();
    }
  }

  private static void check(boolean condition, String message) {
    if (!condition) throw new AssertionError(message);
  }
}
