package crabcraft.net.crabUtilities.media.audio;

import crabcraft.net.crabUtilities.media.audio.TrackResolver.ResolvedTrack;
import crabcraft.net.crabUtilities.media.file.MediaConfig;
import org.concentus.OpusDecoder;

import java.io.IOException;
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
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import com.google.gson.JsonObject;

public final class MediaPlaybackRegressionTest {
  public static void main(String[] args) throws Exception {
    verifyCache();
    verifyConcurrentLookup();
    verifyBoundedProcesses();
    verifyFrames();
    verifyDiscEncoding();
    verifyCacheFiles();
    verifyLocalPlayback();
  }

  // A whole mono packet must fit the voice MTU and decode to exactly one 20 ms tick.
  private static void verifyDiscEncoding() throws Exception {
    for (int mtu : new int[]{512, 1275}) {
      var encoder = new DiscOpusEncoder(mtu);
      var decoder = new OpusDecoder(48_000, 1);
      var random = new Random(760311L);
      short[] pcm = new short[960];
      short[] decoded = new short[960];
      int bytes = 0;
      for (int i = 0; i < 50; i++) {
        for (int j = 0; j < pcm.length; j++) pcm[j] = (short) random.nextInt(-12000, 12001);
        byte[] packet = encoder.encode(pcm);
        check(packet.length > 0 && packet.length <= mtu, "disc packet outside the voice chat MTU");
        check(decoder.decode(packet, 0, packet.length, decoded, 0, decoded.length, false) == 960,
          "decoded disc frame has the wrong duration");
        bytes += packet.length;
      }
      check(bytes * 8 > 150_000, "disc encoder fell back to speech bitrate on broadband input");
      encoder.close();
      check(encoder.isClosed(), "disc encoder stayed open");
    }
  }

  private static void verifyCache() {
    var key = new TrackCache.Key("https://youtu.be/abcdefghijk?si=test");
    check(key.equals(new TrackCache.Key("https://www.youtube.com/watch?v=abcdefghijk")),
      "share links do not reuse the same video resolution");
    check(!key.equals(new TrackCache.Key(key.source() + "&t=60")), "timestamp discarded");
    check(!key.equals(new TrackCache.Key("https://example.org/?next=" + key.source())),
      "unrelated host shared a YouTube resolution");

    long now = 1_900_000_000L;
    var cache = new TrackCache(Clock.fixed(Instant.ofEpochSecond(now), ZoneOffset.UTC));
    var stale = new ResolvedTrack("https://example.org/track?expire=" + (now + 10), "old", null);
    var current = new ResolvedTrack("https://example.org/track?expire=" + (now + 600), "new", null);
    check(!cache.lookup(key, false, () -> stale).cached(), "cold resolution reported a hit");
    check(cache.lookup(key, true, () -> current).track() == current, "explicit refresh ignored");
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
    var key = new TrackCache.Key("https://example.org/track");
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
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.start();
    try {
      verifySpotify(ffmpeg, server);
      verifySoundyErrors(server);
      verifyLavalink(ffmpeg, server, "http://127.0.0.1:" + server.getAddress().getPort(), wav(2));
    } finally {
      server.stop(0);
    }
  }

  private static void verifySpotify(String ffmpeg, HttpServer server) throws Exception {
    String id = UUID.randomUUID().toString().replace("-", "").substring(0, 22);
    String video = UUID.randomUUID().toString().substring(0, 11);
    String isrc = id.substring(0, 12);
    String title = UUID.randomUUID().toString();
    String artist = UUID.randomUUID().toString();
    var settings = new MediaConfig.Providers("", "http://127.0.0.1:" + server.getAddress().getPort(),
      UUID.randomUUID().toString());
    var search = new AtomicInteger();
    var lookup = server.createContext("/v4/loadtracks", exchange -> {
      try (exchange) {
        String query = exchange.getRequestURI().getQuery();
        String result;
        if (query.equals("identifier=https://open.spotify.com/track/" + id)) {
          result = """
            {"loadType":"track","data":{"info":{"sourceName":"spotify","title":"%s","author":"%s",
             "length":12000,"isrc":"%s"}}}
            """.formatted(title, artist, isrc);
        } else if (query.equals("identifier=ytsearch:\"" + isrc + "\"")) {
          search.incrementAndGet();
          result = "{\"loadType\":\"empty\",\"data\":{}}";
        } else if (query.equals("identifier=ytsearch:" + artist + "+" + title)) {
          search.incrementAndGet();
          result = """
            {"loadType":"search","data":[
              {"info":{"sourceName":"http","isStream":false,"length":2000}},
              {"info":{"sourceName":"youtube","isStream":true,"length":2000}},
              {"info":{"sourceName":"youtube","isStream":false,"length":90000}},
              {"info":{"sourceName":"youtube","isStream":false,"length":2200,"identifier":"%s"}}]}
            """.formatted(video);
        } else {
          exchange.sendResponseHeaders(400, -1);
          return;
        }
        byte[] body = result.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
      }
    });
    var attempts = new AtomicInteger();
    var stream = server.createContext("/crab/stream", exchange -> {
      try (exchange) {
        if (!exchange.getRequestURI().getQuery().equals("identifier=https://www.youtube.com/watch?v=" + video)) {
          exchange.sendResponseHeaders(400, -1);
          return;
        }
        int attempt = attempts.incrementAndGet();
        // Only the fourth response is a complete, shorter recording.
        byte[] body = wav(attempt == 4 ? 1 : 2);
        ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN).putShort(44, (short) 4321);
        if (attempt == 7) {
          exchange.sendResponseHeaders(200, -1);
          return;
        }
        // Break the HTTP transfer halfway through a frame, independently of Lavalink's metadata.
        boolean disconnect = attempt == 2 || attempt == 5 || attempt == 6;
        if (disconnect) exchange.getResponseHeaders().set("Connection", "close");
        exchange.sendResponseHeaders(200, body.length);
        int bytes = disconnect ? 44 + 96_000 + FfmpegPcmStream.FRAME_BYTES / 2 : body.length;
        exchange.getResponseBody().write(body, 0, bytes);
      }
    });
    String source = "https://open.spotify.com/intl-gb/track/" + id + "?si=" + UUID.randomUUID();
    var pipeline = new AudioPipeline(ffmpeg, settings);
    var dir = Files.createTempDirectory("disc-retry");
    var cache = new DiscAudioCache(dir, new MediaConfig.DiscCache(true, 1 << 20, 1, 60), Clock.systemUTC());
    try (var audio = pipeline.open(source, 1f, 1, false, () -> false)) {
      check(search.get() == 2 && title.equals(audio.track().title()), "lost Spotify metadata or search fallback");
      check(audio.pcm().readClip(50).size() == 50, "Spotify match did not reach FFmpeg");
      check(attempts.get() == 1, "intentional horn limit triggered a retry");
      try (var disc = pipeline.openDisc(source, 1f, cache, () -> false)) {
        var frames = disc.pcm().readClip(100);
        check(frames.size() == 100 && frames.getFirst()[0] == 4321 && frames.get(50)[0] == 1000
            && frames.get(50)[959] == 1000,
          "retry repeated or lost audio");
        check(attempts.get() == 3 && search.get() == 2, "retry changed the selected recording");
      }
      try (var disc = pipeline.openDisc(source, 1f, cache, () -> false)) {
        var frames = disc.pcm().frames();
        while (frames.get() != null) {}
        check(attempts.get() == 4 && disc.pcm().endedCleanly(), "clean shorter track was retried or rejected");
      }
      try (var disc = pipeline.openDisc(source, 1f, cache, () -> false)) {
        var frames = disc.pcm().frames();
        while (frames.get() != null) {}
        check(attempts.get() == 6 && !disc.pcm().endedCleanly(), "repeated disconnect counted as success");
        String reason = disc.pcm().diagnostic();
        check(reason.contains("input") && reason.contains("played 1000 ms")
            && !reason.contains(id) && !reason.contains(settings.lavalinkPassword()), "unsafe or missing failure detail");
      }
      try (var disc = pipeline.openDisc(source, 1f, cache, () -> false)) {
        check(disc.pcm().readClip(100).size() == 100 && attempts.get() == 8,
          "a connection lost before the first frame bypassed recovery");
      }
    } finally {
      server.removeContext(lookup);
      server.removeContext(stream);
      Files.delete(dir);
    }
  }

  private static void verifySoundyErrors(HttpServer server) throws Exception {
    var settings = new MediaConfig.Providers("", "http://127.0.0.1:" + server.getAddress().getPort(),
      UUID.randomUUID().toString());
    String source = "https://soundcloud.com/" + UUID.randomUUID() + "/" + UUID.randomUUID();
    var requests = new AtomicInteger();
    var response = new AtomicReference<String>();
    var context = server.createContext("/v4/loadtracks", exchange -> {
      try (exchange) {
        requests.incrementAndGet();
        byte[] body = response.get().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
      }
    });
    try {
      var error = new JsonObject();
      error.addProperty("loadType", "error");
      var data = new JsonObject();
      error.add("data", data);
      String marker = "soundy={\"code\":\"SOUNDCLOUD_DRM\",\"title\":\"" + UUID.randomUUID() + "\"}";
      for (String field : List.of("message", "causeStackTrace")) {
        data.addProperty(field, field.equals("message") ? marker :
          UUID.randomUUID() + "\nCaused by: com.waris4ly.soundy.UnplayableTrackException: " + marker + "\n");
        response.set(error.toString());
        var pipeline = new AudioPipeline("", settings);
        for (int i = 0; i < 2; i++) {
          try (var ignored = pipeline.open(source, 1f, 0, false, () -> false)) {
            throw new AssertionError("lost Soundy DRM status on playback attempt " + i);
          } catch (TrackResolver.DrmException expected) {}
        }
        data.remove(field);
      }
      check(requests.get() == 2, "blocked track bypassed lookup backoff");
      data.addProperty("message", "soundy={\"code\":\"SOUNDCLOUD_PREVIEW\",\"title\":\"SOUNDCLOUD_DRM\"}");
      response.set(error.toString());
      try {
        Lavalink.resolve(settings, source);
        throw new AssertionError("accepted preview as track");
      } catch (IOException expected) {
        check(!(expected instanceof TrackResolver.DrmException), "misclassified a preview as DRM");
      }
    } finally {
      server.removeContext(context);
    }
  }

  private static void verifyLavalink(String ffmpeg, HttpServer server, String url, byte[] wav) throws Exception {
    String id = UUID.randomUUID().toString().substring(0, 11);
    String redirectId = UUID.randomUUID().toString().substring(0, 11);
    String password = UUID.randomUUID().toString();
    var requests = new AtomicInteger();
    HttpHandler node = exchange -> {
      try (exchange) {
        requests.incrementAndGet();
        if (!"GET".equals(exchange.getRequestMethod())
            || !password.equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
          exchange.sendResponseHeaders(401, -1);
          return;
        }
        String path = exchange.getRequestURI().getPath();
        byte[] body;
        if (path.equals("/v4/loadtracks")) {
          String query = exchange.getRequestURI().getQuery();
          String video = query.endsWith(id) ? id : redirectId;
          if (!query.equals("identifier=https://www.youtube.com/watch?v=" + video)) {
            exchange.sendResponseHeaders(400, -1);
            return;
          }
          body = """
            {"loadType":"track","data":{"info":{"identifier":"%s","sourceName":"youtube",
            "title":"%s","length":2000,"isStream":false}}}
            """.formatted(video, video).getBytes(java.nio.charset.StandardCharsets.UTF_8);
          exchange.getResponseHeaders().set("Content-Type", "application/json");
        } else if (path.equals("/youtube/stream/" + id)) {
          if (exchange.getRequestURI().getQuery() == null) {
            exchange.sendResponseHeaders(500, -1);
            return;
          }
          if (!"itag=140".equals(exchange.getRequestURI().getQuery())) {
            exchange.sendResponseHeaders(400, -1);
            return;
          }
          body = wav;
          exchange.getResponseHeaders().set("Content-Type", "audio/wav");
        } else {
          exchange.getResponseHeaders().set("Location", url + "/youtube/stream/" + id);
          exchange.sendResponseHeaders(302, -1);
          return;
        }
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
      }
    };
    server.createContext("/v4/loadtracks", node);
    server.createContext("/youtube/stream/", node);
    var bridgeRequests = new AtomicInteger();
    server.createContext("/crab/stream", exchange -> {
      try (exchange) {
        if (bridgeRequests.incrementAndGet() <= 2) {
          exchange.sendResponseHeaders(404, -1);
          return;
        }
        exchange.sendResponseHeaders(200, wav.length);
        exchange.getResponseBody().write(wav);
      }
    });
    var settings = new MediaConfig.Providers("", url, password);
    var pipeline = new AudioPipeline(ffmpeg, settings);
    {
      String share = "https://youtu.be/" + id + "?si=" + UUID.randomUUID();
      try (var audio = pipeline.open(share, 1f, 1, false, () -> false)) {
        check(audio != null && id.equals(audio.track().title()) && audio.track().durationSeconds() == 2,
          "Lavalink metadata missing");
        var frames = audio.pcm().readClip(50);
        check(frames.size() == 50 && frames.getFirst()[0] == 1000, "Lavalink audio did not reach FFmpeg");
      }
      try (var audio = pipeline.open("https://youtu.be/" + redirectId, 1f, 1, false, () -> false)) {
        check(audio == null, "played a redirected Lavalink stream");
      } catch (IOException expected) {
        check(!expected.getMessage().contains(password), "leaked Lavalink credentials");
      }
      // Boosting an already loud disc must not hard-clip or delay its first frame.
      ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN).putShort(44, (short) 24000);
      try (var audio = pipeline.open(share, 2f, 1, false, () -> false)) {
        check(audio != null && bridgeRequests.get() == 3, "installed bridge was not used for YouTube");
        var frames = audio.pcm().readClip(50);
        check(frames.size() == 50 && frames.getFirst()[0] > 30000 && frames.getFirst()[0] < 32767,
          "peak limiter clipped or delayed boosted audio");
      }
      check(requests.get() == 5, "unexpected retry count or followed a Lavalink redirect");
    }
  }

  private static byte[] wav(int seconds) {
    int bytes = seconds * 48_000 * 2;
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
