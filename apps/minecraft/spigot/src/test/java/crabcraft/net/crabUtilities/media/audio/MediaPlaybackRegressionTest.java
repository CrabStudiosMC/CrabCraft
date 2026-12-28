package crabcraft.net.crabUtilities.media.audio;

import crabcraft.net.crabUtilities.media.audio.TrackResolver.ResolvedTrack;
import crabcraft.net.crabUtilities.media.file.MediaConfig;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import com.sun.net.httpserver.HttpServer;

public final class MediaPlaybackRegressionTest {
  public static void main(String[] args) throws Exception {
    verifyCache();
    verifyConcurrentLookup();
    verifyBoundedProcesses();
    verifyFrames();
    verifyCacheFiles();
    verifyLocalPlayback();
  }

  private static void verifyCache() {
    var key = new TrackCache.Key("https://youtu.be/abcdefghijk?si=test", "");
    check(key.equals(new TrackCache.Key("https://www.youtube.com/watch?v=abcdefghijk", "")),
      "share links do not reuse the same video resolution");
    check(TrackResolver.providerHost("youtu.be").equals(TrackResolver.providerHost("www.youtube.com"))
        && !TrackResolver.providerHost("notyoutube.com").equals("youtube.com"), "provider cooldown scope");
    check(!key.equals(new TrackCache.Key(key.source(), "other-account")), "cookie scopes mixed");
    check(!key.equals(new TrackCache.Key(key.source() + "&t=60", "")), "timestamp discarded");
    check(!key.equals(new TrackCache.Key("https://example.org/?next=" + key.source(), "")),
      "unrelated host shared a YouTube resolution");

    long now = 1_900_000_000L;
    var cache = new TrackCache(Clock.fixed(Instant.ofEpochSecond(now), ZoneOffset.UTC));
    var stale = new ResolvedTrack("https://example.org/track?expire=" + (now + 10), "old", null);
    var current = new ResolvedTrack("https://example.org/track?expire=" + (now + 600), "new", null);
    check(!cache.lookup(key, false, () -> stale).cached(), "cold resolution reported a hit");
    check(cache.lookup(key, false, () -> current).track() == current, "nearly expired URL reused");
    cache.invalidate(key, stale);
    cache.backoff(key, stale);
    check(cache.lookup(key, false, () -> null).track() == current, "old failure removed newer resolution");
    cache.backoff(key, current);
    check(cache.lookup(key, true, () -> current).track() == null, "failed decode retried immediately");
    cache = new TrackCache(Clock.fixed(Instant.ofEpochSecond(now), ZoneOffset.UTC));
    cache.lookup(key, false, () -> current);
    cache.invalidate(key, current);
    check(cache.lookup(key, false, () -> null).track() == null, "invalidation did not remove stale URL");
    check(cache.lookup(key, false, () -> current).track() == null, "failed source retried immediately");
    check(cache.lookup(key, true, () -> current).track() == null, "refresh bypassed provider backoff");
  }

  private static void verifyConcurrentLookup() throws Exception {
    var cache = new TrackCache(Clock.systemUTC());
    var key = new TrackCache.Key("https://example.org/track", "");
    var resolved = new ResolvedTrack(key.source(), "track", 3);
    var count = new AtomicInteger();
    var start = new CountDownLatch(1);
    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      var requests = IntStream.range(0, 32).mapToObj(i -> workers.submit(() -> {
        start.await();
        return cache.lookup(key, false, () -> {
          count.incrementAndGet();
          try { Thread.sleep(50); } catch (InterruptedException e) { throw new AssertionError(e); }
          return resolved;
        }).track();
      })).toList();
      start.countDown();
      for (var request : requests) check(request.get(5, TimeUnit.SECONDS) == resolved, "lost resolution");
    }
    check(count.get() == 1, "32 simultaneous plays launched " + count + " extractors");
  }

  private static void verifyBoundedProcesses() throws Exception {
    var result = MediaProcess.run(fixture("pipes"), 10);
    check(result.exitCode() == 0 && result.output().length == MediaProcess.MAX_OUTPUT_BYTES + 1
        && result.error().length() == 4096, "large subprocess pipes were blocked or unbounded");
    check(!TrackResolver.failureMessage(new MediaProcess.Result(1, new byte[0],
        "HTTP 403 https://host/?secret=token")).contains("secret"), "provider URL leaked in logs");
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
    var runtimeChecks = new AtomicInteger();
    Path temp = Files.createTempDirectory(Path.of("."), "crab-extraction");
    var extractor = ytDlpPath == null ? null : new BinaryProvisioner.Extractor(ytDlpPath, temp, () -> {
      runtimeChecks.incrementAndGet();
      return "";
    });
    var server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
    byte[] wav = wav();
    var requests = new AtomicInteger();
    var decoderAgent = new AtomicReference<String>();
    var extractorAgent = new AtomicReference<String>();
    server.createContext("/", exchange -> {
      try (exchange) {
        requests.incrementAndGet();
        decoderAgent.set(exchange.getRequestHeaders().getFirst("User-Agent"));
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
    AtomicInteger pageRequests = new AtomicInteger();
    AtomicInteger staleRequests = new AtomicInteger();
    server.createContext("/player", exchange -> {
      try (exchange) {
        int revision = pageRequests.incrementAndGet();
        extractorAgent.set(exchange.getRequestHeaders().getFirst("User-Agent"));
        byte[] html = ("<html><head><title>Local fixture</title></head><body><audio controls>"
            + "<source src=\"/audio" + revision + ".wav\" type=\"audio/wav\"></audio></body></html>")
            .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/html");
        exchange.sendResponseHeaders(200, html.length);
        exchange.getResponseBody().write(html);
      }
    });
    server.createContext("/audio1.wav", exchange -> {
      try (exchange) {
        staleRequests.incrementAndGet();
        exchange.sendResponseHeaders(403, -1);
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
    var settings = new MediaConfig.Providers("", "", "", "", "");
    try (var pipeline = new AudioPipeline(ffmpeg, extractor,
        MediaDestinationPolicy.forTrustedLofiConfiguration(), settings)) {
      try (var audio = pipeline.open(url + "/clip.wav", 1f, 1, false, () -> false)) {
        check(audio != null, "direct file could not start");
        var frames = audio.pcm().frames();
        int count = 0;
        while (frames.get() != null) count++;
        check(count == 50, "one-second FFmpeg clip yielded " + count + " frames");
      }
      check(requests.get() == 1, "direct audio made redundant network requests");
      check(runtimeChecks.get() == 0, "direct playback waited for JavaScript setup");
      if (extractor != null) {
        try (var audio = pipeline.open(url + "/source", 0.5f, 1, false, () -> false)) {
          check(audio != null && audio.pcm().frames().get()[0] == 500, "yt-dlp → FFmpeg volume or playback failed");
        }
        var stale = pipeline.resolve(url + "/player");
        check(stale != null && stale.streamUrl().endsWith("/audio1.wav"), "fixture did not cache initial URL");
        try (var audio = pipeline.open(url + "/player", 1f, 1, false, () -> false)) {
          check(audio != null && audio.track().streamUrl().endsWith("/audio2.wav"),
            "stale cached URL did not recover with a fresh URL");
        }
        check(extractorAgent.get() != null && extractorAgent.get().equals(decoderAgent.get()),
          "playback user agent differed from the extracted source");
        check(pageRequests.get() == 2 && staleRequests.get() == 1, "stale URL retried too many times");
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
        check(runtimeChecks.get() == 1, "extractors did not share one runtime");
        System.out.println("Verified local yt-dlp extraction, HTTP 429 cooldown, stale URL refresh and FFmpeg decoding.");
      }
    } finally {
      server.stop(0);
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
