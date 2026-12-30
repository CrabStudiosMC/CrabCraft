package crabcraft.net.crabUtilities.media.audio;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.UUID;

public final class MediaSecurityRegressionTest {
  public static void main(String[] args) throws Exception {
    verifyPlaylistCompletion();
    var settings = new crabcraft.net.crabUtilities.media.file.MediaConfig.Providers(
      "", "http://127.0.0.1:1", java.util.UUID.randomUUID().toString());
    var pipeline = new AudioPipeline("", settings);
    for (String link : java.util.List.of("http://localhost/admin", "file:///tmp/test",
        "http://127.0.0.1/test", "https://www.youtube.com@localhost/test",
        "https://bandcamp.com.invalid/test", "https://twitch.tv:8080/test", "https://example.invalid/test.wav")) {
      check(pipeline.open(link, 1, 0, false, () -> false) == null, "accepted unsupported playback URL");
    }
  }

  private static void verifyPlaylistCompletion() {
    verifyDecoder(0, 0, 0, false);       // no audio
    verifyDecoder(1920, 1, 1, false);    // one frame before a decoder failure
    verifyDecoder(1921, 0, 1, false);    // truncated final sample
    verifyDecoder(1922, 0, 2, true);     // legitimate short final frame
    verifyDecoder(1920 * 51, 0, 51, true); // more than a full queue
  }

  private static void verifyDecoder(int byteCount, int exitCode, int frames, boolean success) {
    Process decoder = new Process() {
      @Override public InputStream getInputStream() { return new ByteArrayInputStream(new byte[byteCount]); }
      @Override public OutputStream getOutputStream() { return OutputStream.nullOutputStream(); }
      @Override public InputStream getErrorStream() { return InputStream.nullInputStream(); }
      @Override public int waitFor() { return exitCode; }
      @Override public int exitValue() { return exitCode; }
      @Override public void destroy() {}
    };
    var pcm = new FfmpegPcmStream(decoder);
    try {
      var supplier = pcm.frames();
      for (int i = 0; i < frames; i++) {
        check(!pcm.endedCleanly(), "playlist can advance before buffered audio is consumed");
        check(supplier.get() != null, "lost a decoded frame");
      }
      check(supplier.get() == null, "expected end of decoded audio");
      check(pcm.endedCleanly() == success, "wrong playlist outcome for " + byteCount + " bytes and exit " + exitCode);
    } finally {
      pcm.close();
    }
  }

  private static void check(boolean condition, String message) {
    if (!condition) throw new AssertionError(message);
  }
}
