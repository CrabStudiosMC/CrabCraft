package crabcraft.net.crabUtilities.media.audio;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import crabcraft.net.crabUtilities.media.audio.TrackResolver.ResolvedTrack;
import crabcraft.net.crabUtilities.media.file.MediaConfig;
import crabcraft.net.crabUtilities.media.source.MediaSourceKind;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Credentials stay on the fixed node origin. Redirects are rejected. */
final class Lavalink {
  private final URI node;
  private final String password;
  private final String query;

  private Lavalink(MediaConfig.Providers settings, String source) throws IOException {
    this.query = query(source);
    try {
      node = URI.create(settings.lavalinkUrl());
    } catch (IllegalArgumentException e) {
      throw new IOException("invalid Lavalink origin");
    }
    password = settings.lavalinkPassword();
    if (node.getHost() == null || node.getUserInfo() != null || node.getPort() > 65535
        || (!node.getPath().isEmpty() && !node.getPath().equals("/"))
        || node.getQuery() != null || node.getFragment() != null
        || !("https".equalsIgnoreCase(node.getScheme()) || "http".equalsIgnoreCase(node.getScheme()))) {
      throw new IOException("Set media.providers.lavalink.url to the HTTP(S) origin of your node");
    }
    if (password.isBlank() || password.contains("\r") || password.contains("\n")) {
      throw new IOException("missing or invalid Lavalink password");
    }
  }

  static ResolvedTrack resolve(MediaConfig.Providers settings, String source) throws IOException {
    var service = MediaSourceKind.forUrl(source);
    if (service == null) throw new IOException("unsupported media link");
    var node = new Lavalink(settings, source);
    try {
      var result = node.load(node.query);
      String type = result.get("loadType").getAsString();
      if (service == MediaSourceKind.SOUNDCLOUD && "error".equals(type)
          && soundyDrm(result.getAsJsonObject("data"))) {
        throw new TrackResolver.DrmException();
      }
      if (!"track".equals(type)) {
        throw new IOException("Lavalink could not load this track");
      }
      var info = result.getAsJsonObject("data").getAsJsonObject("info");
      if (!service.permissionSuffix().equals(info.get("sourceName").getAsString())) {
        throw new IOException("Lavalink returned a different service");
      }
      String title = info.get("title").getAsString();
      if (service == MediaSourceKind.SPOTIFY) info = node.spotifyMatch(info);
      String video = null;
      if (service == MediaSourceKind.YOUTUBE || service == MediaSourceKind.SPOTIFY) {
        video = info.get("identifier").getAsString();
        if (!video.matches("[a-zA-Z0-9_-]{11}")) throw new IOException("invalid YouTube video ID");
        if (service == MediaSourceKind.SPOTIFY) {
          node = new Lavalink(settings, "https://www.youtube.com/watch?v=" + video);
        }
      }
      long seconds = info.get("length").getAsLong() / 1000;
      Integer duration = info.get("isStream").getAsBoolean() || seconds < 1 || seconds > Integer.MAX_VALUE
        ? null : (int) seconds;
      return new ResolvedTrack(source, title, duration, node, video);
    } catch (RuntimeException e) {
      throw new IOException("invalid Lavalink track metadata", e);
    }
  }

  private static String query(String identifier) {
    return "?identifier=" + URLEncoder.encode(identifier, StandardCharsets.UTF_8);
  }

  private JsonObject load(String query) throws IOException {
    try (var input = request("/v4/loadtracks" + query, "lookup")) {
      byte[] bytes = input.readNBytes(MediaProcess.MAX_OUTPUT_BYTES + 1);
      if (bytes.length > MediaProcess.MAX_OUTPUT_BYTES) throw new IOException("oversized Lavalink metadata");
      return JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
    }
  }

  // LavaSrc supplies the metadata. CrabStream only accepts direct YouTube and SoundCloud identifiers.
  private JsonObject spotifyMatch(JsonObject spotify) throws IOException {
    long length = spotify.get("length").getAsLong();
    var isrc = spotify.get("isrc");
    if (isrc != null && !isrc.isJsonNull() && isrc.getAsString().matches("[A-Za-z0-9]{12}")) {
      var match = searchYoutube("\"" + isrc.getAsString() + "\"", length);
      if (match != null) return match;
    }
    var match = searchYoutube(spotify.get("author").getAsString() + " " + spotify.get("title").getAsString(), length);
    if (match == null) throw new IOException("No matching YouTube audio for Spotify track");
    return match;
  }

  private JsonObject searchYoutube(String terms, long length) throws IOException {
    var result = load(query("ytsearch:" + terms));
    if (!"search".equals(result.get("loadType").getAsString())) return null;
    for (var entry : result.getAsJsonArray("data")) {
      var info = entry.getAsJsonObject().getAsJsonObject("info");
      if (!"youtube".equals(info.get("sourceName").getAsString()) || info.get("isStream").getAsBoolean()) continue;
      long duration = info.get("length").getAsLong();
      if (duration > 0 && Math.abs(duration - length) <= 15_000) return info;
    }
    return null;
  }

  // Soundy appends JSON to its message. Lavalink may wrap it in a FriendlyException.
  private static boolean soundyDrm(JsonObject error) {
    if (error == null) return false;
    for (String field : List.of("message", "cause", "causeStackTrace")) {
      var value = error.get(field);
      if (value == null || !value.isJsonPrimitive()) continue;
      for (String line : value.getAsString().split("\\n")) {
        int marker = line.indexOf("soundy={");
        if (marker < 0) continue;
        var details = JsonParser.parseString(line.substring(marker + "soundy=".length())).getAsJsonObject();
        var code = details.get("code");
        return code != null && code.isJsonPrimitive() && "SOUNDCLOUD_DRM".equals(code.getAsString());
      }
    }
    return false;
  }

  InputStream audio(String video) throws IOException {
    // Prefer Lavalink's player. Only a missing route should select the stock endpoint.
    var player = request("/crab/stream" + query, "CrabStream", video == null ? 0 : 404);
    if (player != null) return player;
    String path = "/youtube/stream/" + video;
    // Some formats have no direct URL and youtube-source rc.1 throws HTTP 500.
    var stream = request(path, "YouTube stream", 500);
    return stream != null ? stream : request(path + "?itag=140", "YouTube AAC retry");
  }

  private InputStream request(String path, String operation) throws IOException {
    return request(path, operation, 0);
  }

  private InputStream request(String path, String operation, int fallbackStatus) throws IOException {
    var connection = (HttpURLConnection) node.resolve(path).toURL().openConnection(Proxy.NO_PROXY);
    connection.setInstanceFollowRedirects(false);
    connection.setConnectTimeout(10_000);
    connection.setReadTimeout(15_000);
    connection.setRequestProperty("Authorization", password);
    try {
      int status = connection.getResponseCode();
      if (status == 200) return connection.getInputStream();
      if (status == fallbackStatus) {
        connection.disconnect();
        return null;
      }
      if (status == 404 && path.startsWith("/crab/stream")) {
        throw new IOException("Lavalink has no stream for this track. Check the crab-stream plugin");
      }
      throw new IOException("Lavalink " + operation + " failed (HTTP " + status + ")");
    } catch (IOException e) {
      connection.disconnect();
      throw e;
    }
  }
}
