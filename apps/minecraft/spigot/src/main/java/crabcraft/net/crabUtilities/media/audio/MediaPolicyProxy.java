package crabcraft.net.crabUtilities.media.audio;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;

/**
 * Loopback HTTP proxy that resolves every request through {@link MediaDestinationPolicy}. Redirects
 * and nested manifest requests create new proxy requests and are therefore revalidated.
 */
public final class MediaPolicyProxy implements Closeable {
  private static final int MAX_HEADER_BYTES = 32 * 1024;
  private static final int MAX_REQUEST_BODY_BYTES = 1024 * 1024;
  private static final int CONNECT_TIMEOUT_MILLIS = 10_000;

  record Upstream(MediaDestinationPolicy.ApprovedDestination destination,
                  String proxyAuthorisation) {}

  private record Request(String method, String target, String version, List<String> headers) {}

  private final ServerSocket listener;
  // A CONNECT needs two independent relays. Never queue one direction behind the other.
  static final int MAX_CLIENTS = 64;
  private final Semaphore slots = new Semaphore(MAX_CLIENTS);
  private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
  private final MediaDestinationPolicy policy;
  private volatile Upstream upstream;
  private volatile boolean closed;

  public MediaPolicyProxy(MediaDestinationPolicy policy, String upstreamProxy) throws IOException {
    this.policy = policy;
    this.upstream = parseUpstream(policy, upstreamProxy);
    listener = new ServerSocket();
    listener.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
    Thread.ofVirtual().name("CD-media-proxy").start(this::acceptLoop);
  }

  void reconfigure(Upstream upstream) {
    this.upstream = upstream;
  }

  public String url() {
    return "http://127.0.0.1:" + listener.getLocalPort();
  }

  static Upstream parseUpstream(MediaDestinationPolicy policy, String configured)
      throws IOException {
    if (configured == null || configured.isBlank()) return null;
    final URI configuredUri;
    try {
      configuredUri = new URI(configured);
    } catch (URISyntaxException e) {
      throw new IOException("providers.yt-dlp-proxy is not a valid URI", e);
    }
    final URI sanitised;
    try {
      sanitised = new URI(configuredUri.getScheme(), null, configuredUri.getHost(),
        configuredUri.getPort(), configuredUri.getPath(), configuredUri.getQuery(),
        configuredUri.getFragment());
    } catch (URISyntaxException e) {
      throw new IOException("providers.yt-dlp-proxy is not a valid URI", e);
    }
    MediaDestinationPolicy.ApprovedDestination destination =
      policy.approveConfiguredProxy(sanitised.toString());
    URI uri = destination.uri();
    if (!uri.getScheme().equalsIgnoreCase("http")
        || (uri.getPath() != null && !uri.getPath().isEmpty() && !uri.getPath().equals("/"))
        || uri.getQuery() != null || uri.getFragment() != null) {
      throw new IOException("providers.yt-dlp-proxy must be an HTTP proxy URL");
    }
    String authorisation = null;
    if (configuredUri.getUserInfo() != null) {
      authorisation = "Basic " + Base64.getEncoder().encodeToString(
        configuredUri.getUserInfo().getBytes(StandardCharsets.UTF_8));
    }
    return new Upstream(destination, authorisation);
  }

  private void acceptLoop() {
    while (!closed) {
      try {
        Socket client = listener.accept();
        if (!slots.tryAcquire()) {
          client.close();
          continue;
        }
        try {
          workers.execute(() -> handle(client));
        } catch (RejectedExecutionException e) {
          slots.release();
          client.close();
        }
      } catch (IOException e) {
        if (!closed) close();
      }
    }
  }

  private void handle(Socket client) {
    try {
      client.setSoTimeout(30_000);
      var input = new BufferedInputStream(client.getInputStream());
      Request request = readRequest(input);
      if (request == null) return;
      if (request.method().equalsIgnoreCase("CONNECT")) handleConnect(client, input, request, upstream);
      else handleHttp(client, input, request, upstream);
    } catch (Exception e) {
      try {
        if (!closed) sendError(client, 502, "Media destination rejected");
      } catch (IOException ignored) {
      }
    } finally {
      slots.release();
      try {
        client.close();
      } catch (IOException ignored) {
      }
    }
  }

  private void handleConnect(Socket client, InputStream input, Request request, Upstream upstream)
      throws IOException {
    String authority = request.target();
    int separator = authority.lastIndexOf(':');
    if (separator <= 0 || separator == authority.length() - 1) {
      throw new IOException("invalid CONNECT authority");
    }
    String host = authority.substring(0, separator);
    if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
    int port;
    try {
      port = Integer.parseInt(authority.substring(separator + 1));
    } catch (NumberFormatException e) {
      throw new IOException("invalid CONNECT port", e);
    }
    MediaDestinationPolicy.ApprovedDestination target =
      policy.approve("https://" + bracketHost(host) + ":" + port + "/");

    try (Socket remote = openRemote(target, port, upstream)) {
      var responseInput = new BufferedInputStream(remote.getInputStream());
      if (upstream != null) {
        String upstreamTarget = MediaDestinationPolicy.addressLiteral(target.addresses()[0]) + ":" + port;
        var out = new BufferedOutputStream(remote.getOutputStream());
        writeAscii(out, "CONNECT " + upstreamTarget + " HTTP/1.1\r\n");
        writeAscii(out, "Host: " + authority + "\r\n");
        if (upstream.proxyAuthorisation() != null) {
          writeAscii(out,
            "Proxy-Authorization: " + upstream.proxyAuthorisation() + "\r\n");
        }
        writeAscii(out, "\r\n");
        out.flush();
        byte[] response = readHeaders(responseInput);
        client.getOutputStream().write(response);
        String status = new String(response, StandardCharsets.ISO_8859_1).lines()
          .findFirst().orElse("");
        if (!status.contains(" 200 ")) return;
      } else {
        writeAscii(client.getOutputStream(), "HTTP/1.1 200 Connection Established\r\n\r\n");
      }
      // A player can spend minutes only receiving data. Keep the upstream idle timeout for dead streams.
      client.setSoTimeout(0);
      // Once CONNECT succeeds the socket carries opaque data. Never append an HTTP error.
      try {
        relayTunnel(client, input, remote, responseInput);
      } catch (IOException ignored) {
        // Closing either peer ends the tunnel.
      }
    }
  }

  private void handleHttp(Socket client, InputStream input, Request request, Upstream upstream) throws IOException {
    MediaDestinationPolicy.ApprovedDestination target =
      policy.approve(request.target());
    try (Socket remote = openRemote(target, target.port(), upstream)) {
      URI uri = target.uri();
      String path = uri.getRawPath();
      if (path == null || path.isEmpty()) path = "/";
      if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();
      String requestTarget = path;
      if (upstream != null) {
        requestTarget = uri.getScheme() + "://"
          + MediaDestinationPolicy.addressLiteral(target.addresses()[0]) + ":" + target.port() + path;
      }

      var out = new BufferedOutputStream(remote.getOutputStream());
      writeAscii(out, request.method() + " " + requestTarget + " " + request.version() + "\r\n");
      for (String header : request.headers()) {
        String lower = header.toLowerCase(Locale.ROOT);
        if (lower.startsWith("connection:") || lower.startsWith("proxy-connection:")
            || lower.startsWith("proxy-authorization:")) {
          continue;
        }
        writeAscii(out, header + "\r\n");
      }
      if (upstream != null && upstream.proxyAuthorisation() != null) {
        writeAscii(out,
          "Proxy-Authorization: " + upstream.proxyAuthorisation() + "\r\n");
      }
      writeAscii(out, "Connection: close\r\n\r\n");
      copyRequestBody(input, out, request.headers());
      out.flush();
      remote.getInputStream().transferTo(client.getOutputStream());
    }
  }

  private static void copyRequestBody(InputStream client, OutputStream remote, List<String> headers)
      throws IOException {
    long contentLength = 0;
    for (String header : headers) {
      String lower = header.toLowerCase(Locale.ROOT);
      if (lower.startsWith("transfer-encoding:") && lower.contains("chunked")) {
        throw new IOException("chunked proxy request bodies are not supported");
      }
      if (!lower.startsWith("content-length:")) continue;
      try {
        contentLength = Long.parseLong(header.substring(header.indexOf(':') + 1).trim());
      } catch (NumberFormatException e) {
        throw new IOException("invalid proxy request content length", e);
      }
    }
    if (contentLength < 0 || contentLength > MAX_REQUEST_BODY_BYTES) {
      throw new IOException("proxy request body is too large");
    }
    if (contentLength == 0) return;
    byte[] buffer = new byte[(int) Math.min(16 * 1024, contentLength)];
    long remaining = contentLength;
    while (remaining > 0) {
      int read = client.read(buffer, 0, (int) Math.min(buffer.length, remaining));
      if (read < 0) throw new IOException("truncated proxy request body");
      remote.write(buffer, 0, read);
      remaining -= read;
    }
  }

  private Socket openRemote(MediaDestinationPolicy.ApprovedDestination target, int port,
                            Upstream upstream) throws IOException {
    MediaDestinationPolicy.ApprovedDestination connectTarget =
      upstream == null ? target : upstream.destination();
    int connectPort = upstream == null ? port : connectTarget.port();
    IOException last = null;
    for (InetAddress address : connectTarget.addresses()) {
      Socket socket = new Socket();
      try {
        socket.connect(new InetSocketAddress(address, connectPort), CONNECT_TIMEOUT_MILLIS);
        socket.setSoTimeout(30_000);
        return socket;
      } catch (IOException e) {
        last = e;
        try {
          socket.close();
        } catch (IOException ignored) {
        }
      }
    }
    throw last != null ? last : new IOException("media destination did not resolve");
  }

  private void relayTunnel(Socket client, InputStream request, Socket remote, InputStream response)
      throws IOException {
    var upstreamRelay = workers.submit(() -> {
      try {
        request.transferTo(remote.getOutputStream());
      } catch (IOException ignored) {
      } finally {
        try {
          remote.shutdownOutput();
        } catch (IOException ignored) {
        }
      }
    });
    try {
      response.transferTo(client.getOutputStream());
    } finally {
      upstreamRelay.cancel(true);
    }
  }

  private static Request readRequest(InputStream input) throws IOException {
    byte[] raw = readHeaders(input);
    String text = new String(raw, StandardCharsets.ISO_8859_1);
    List<String> lines = text.lines().toList();
    if (lines.isEmpty()) return null;
    String[] first = lines.getFirst().split(" ", 3);
    if (first.length != 3) throw new IOException("invalid proxy request line");
    List<String> headers = new ArrayList<>();
    for (int i = 1; i < lines.size(); i++) {
      if (!lines.get(i).isEmpty()) headers.add(lines.get(i));
    }
    return new Request(first[0], first[1], first[2], headers);
  }

  private static byte[] readHeaders(InputStream input) throws IOException {
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    int state = 0;
    while (output.size() < MAX_HEADER_BYTES) {
      int value = input.read();
      if (value < 0) break;
      output.write(value);
      state = switch (state) {
        case 0 -> value == '\r' ? 1 : 0;
        case 1 -> value == '\n' ? 2 : 0;
        case 2 -> value == '\r' ? 3 : 0;
        case 3 -> value == '\n' ? 4 : 0;
        default -> state;
      };
      if (state == 4) return output.toByteArray();
    }
    throw new IOException("proxy header is missing or too large");
  }

  private static void sendError(Socket client, int status, String message) throws IOException {
    if (client == null || client.isClosed()) return;
    writeAscii(client.getOutputStream(),
      "HTTP/1.1 " + status + " " + message + "\r\nConnection: close\r\nContent-Length: 0\r\n\r\n");
  }

  private static void writeAscii(OutputStream output, String value) throws IOException {
    output.write(value.getBytes(StandardCharsets.ISO_8859_1));
  }

  private static String bracketHost(String host) {
    return host.indexOf(':') >= 0 ? "[" + host + "]" : host;
  }

  @Override
  public void close() {
    if (closed) return;
    closed = true;
    try {
      listener.close();
    } catch (IOException ignored) {
    }
    workers.shutdownNow();
  }
}
