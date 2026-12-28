package crabcraft.net.crabUtilities.media.audio;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Subprocess plumbing shared by the resolver, binary checks and decoder. */
final class MediaProcess {
  static final int MAX_OUTPUT_BYTES = 64 * 1024;
  private static final int MAX_ERROR_BYTES = 4096;

  private MediaProcess() {}

  static ProcessBuilder builder(List<String> command) {
    ProcessBuilder builder = new ProcessBuilder(command);
    builder.environment().keySet().removeIf(key ->
      key.equalsIgnoreCase("http_proxy") || key.equalsIgnoreCase("https_proxy")
        || key.equalsIgnoreCase("all_proxy") || key.equalsIgnoreCase("no_proxy"));
    return builder;
  }

  record Result(int exitCode, byte[] output, String error) {}

  /** Drain both pipes during execution. Waiting for exit first can deadlock on a full pipe. */
  static Result run(List<String> command, int timeoutSeconds) throws IOException, InterruptedException {
    return run(command, timeoutSeconds, null);
  }

  static Result run(List<String> command, int timeoutSeconds, Path tempDirectory)
      throws IOException, InterruptedException {
    var builder = builder(command);
    if (tempDirectory != null) {
      String temp = extractionDirectory(tempDirectory).toString();
      for (String key : List.of("TMPDIR", "TMP", "TEMP")) builder.environment().put(key, temp);
    }
    Process process = builder.start();
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
    var output = drain(process.getInputStream(), MAX_OUTPUT_BYTES + 1);
    var error = drain(process.getErrorStream(), MAX_ERROR_BYTES);
    try {
      process.getOutputStream().close();
      if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) throw new TimeoutException();
      return new Result(process.exitValue(),
        output.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS),
        new String(error.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS), StandardCharsets.UTF_8).trim());
    } catch (TimeoutException e) {
      throw new IOException("process timed out after " + timeoutSeconds + "s", e);
    } catch (ExecutionException e) {
      throw new IOException("could not read process output", e.getCause());
    } finally {
      if (process.isAlive()) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
      }
      output.cancel(true);
      error.cancel(true);
    }
  }

  // PyInstaller unpacks native libraries before yt-dlp can parse any command-line options.
  private static Path extractionDirectory(Path path) throws IOException {
    Path dir = path.toAbsolutePath().normalize();
    try {
      if (Files.notExists(dir, LinkOption.NOFOLLOW_LINKS)) {
        if (dir.getFileSystem().supportedFileAttributeViews().contains("posix")) {
          var permissions = PosixFilePermissions.fromString("rwx------");
          Files.createDirectories(dir, PosixFilePermissions.asFileAttribute(permissions));
        } else {
          Files.createDirectories(dir);
        }
      }
      if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS) || !Files.isWritable(dir) || !Files.isExecutable(dir)) {
        throw new IOException("expected a writable, searchable directory");
      }
      return dir;
    } catch (IOException e) {
      throw new IOException("Cannot prepare yt-dlp extraction directory " + dir + ": " + e.getMessage(), e);
    }
  }

  private static FutureTask<byte[]> drain(InputStream stream, int limit) {
    FutureTask<byte[]> task = new FutureTask<>(() -> {
      try (stream) {
        byte[] bytes = stream.readNBytes(limit);
        stream.transferTo(OutputStream.nullOutputStream());
        return bytes;
      }
    });
    Thread.startVirtualThread(task);
    return task;
  }
}
