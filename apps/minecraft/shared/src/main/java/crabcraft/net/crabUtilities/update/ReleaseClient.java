package crabcraft.net.crabUtilities.update;

import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;

import static crabcraft.net.crabUtilities.update.UpdateExceptions.*;

/** One HTTP client per check, including the manifest and both asset downloads. */
public final class ReleaseClient implements AutoCloseable {
    public static final long MAX_UPDATE_BYTES = 128L * 1024 * 1024;
    private static final int MAX_CHECKSUM_BYTES = 64 * 1024;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    private final String token;
    private final String userAgent;

    public ReleaseClient(String token, String userAgent) {
        this.token = token;
        this.userAgent = userAgent;
    }

    @Override
    public void close() {
        http.close();
    }

    private HttpRequest request(String url, String accept, int timeoutSeconds) {
        var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(timeoutSeconds))
                .header("Accept", accept).header("User-Agent", userAgent);
        if (token != null && !token.isEmpty()) request.header("Authorization", "Bearer " + token);
        return request.build();
    }

    ReleaseInfo latest(String repo, String asset) throws IOException, InterruptedException {
        String url = "https://api.github.com/repos/" + repo + "/releases/latest";
        var response = http.send(request(url, "application/vnd.github+json", 60), HttpResponse.BodyHandlers.ofString());
        int code = response.statusCode();
        if (code == 404) throw new NoReleaseException("No releases found for " + repo);
        if (code == 403 && response.headers().firstValue("X-RateLimit-Remaining").orElse("").equals("0")) {
            throw new RateLimitedException("GitHub rate limit reached; set auto-update.github-token to raise it");
        }
        if (code / 100 != 2) {
            String body = response.body();
            String reason = body.length() > 200 ? body.substring(0, 200) + "..." : body;
            throw new IOException((code == 403 ? "" : "HTTP ") + code + " from GitHub: " + reason);
        }
        return parseRelease(new JSONObject(response.body()), asset);
    }

    static ReleaseInfo parseRelease(JSONObject json, String asset) throws IOException {
        String tag = json.optString("tag_name", "");
        var assets = json.optJSONArray("assets");
        if (assets == null || assets.length() == 0) throw new AssetNotFoundException("Release " + tag + " has no assets");

        JSONObject jar = null;
        String checksum = null;
        for (int i = 0; i < assets.length(); i++) {
            var entry = assets.getJSONObject(i);
            String name = entry.optString("name");
            if (name.equals(asset)) jar = entry;
            if (name.equals("SHA256SUMS.txt")) checksum = entry.optString("url");
        }
        if (jar == null) throw new AssetNotFoundException("Release " + tag + " has no asset named " + asset);
        // GitHub's API URL plus octet-stream also works for private repositories.
        return new ReleaseInfo(tag, SemVer.parse(tag), asset, jar.optString("url"), checksum,
                jar.optLong("size", 0), json.optBoolean("prerelease"));
    }

    @FunctionalInterface
    public interface Publisher {
        Path publish(Path verified, String checksum) throws IOException;
    }

    public Path download(ReleaseInfo release, Path directory, Publisher publisher)
            throws IOException, InterruptedException, NoSuchAlgorithmException {
        if (release.checksumUrl() == null || release.checksumUrl().isBlank()) {
            throw new IOException("Release is missing SHA256SUMS.txt");
        }
        String expected = checksum(release.checksumUrl(), release.jarAssetName());
        long size = release.size();
        if (size <= 0 || size > MAX_UPDATE_BYTES) throw new IOException("Release asset has an invalid size: " + size);

        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        Path part = Files.createTempFile(directory, ".crabutilities-", ".part");
        try {
            var response = asset(release.jarUrl(), 300);
            try (var in = response.body(); var out = Files.newOutputStream(part)) {
                if (response.headers().firstValueAsLong("Content-Length").orElse(-1) > size) {
                    throw new IOException("Release asset exceeds its declared size");
                }
                long downloaded = 0;
                byte[] buffer = new byte[8192];
                for (int n; (n = in.read(buffer)) != -1;) {
                    downloaded += n;
                    if (downloaded > size) throw new IOException("Release asset exceeds its declared size");
                    sha.update(buffer, 0, n);
                    out.write(buffer, 0, n);
                }
                if (downloaded != size) throw new IOException("Release asset size mismatch: expected " + size + ", got " + downloaded);
            }

            String actual = HexFormat.of().formatHex(sha.digest());
            if (!expected.equalsIgnoreCase(actual)) {
                throw new ChecksumMismatchException("SHA-256 mismatch for " + release.jarAssetName()
                        + ": expected " + expected + ", got " + actual);
            }
            return publisher.publish(part, actual);
        } finally {
            Files.deleteIfExists(part);
        }
    }

    private HttpResponse<InputStream> asset(String url, int timeout) throws IOException, InterruptedException {
        var response = http.send(request(url, "application/octet-stream", timeout), HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() / 100 == 2) return response;
        response.body().close();
        throw new IOException("HTTP " + response.statusCode() + " downloading " + url);
    }

    private String checksum(String url, String assetName) throws IOException, InterruptedException {
        try (var in = asset(url, 30).body()) {
            byte[] bytes = in.readNBytes(MAX_CHECKSUM_BYTES + 1);
            if (bytes.length > MAX_CHECKSUM_BYTES) throw new IOException("Checksum file exceeds 64 KiB");
            for (String line : new String(bytes, StandardCharsets.UTF_8).split("\\R")) {
                String[] fields = line.trim().split("\\s+\\*?", 2);
                if (fields.length != 2 || fields[0].startsWith("#") || !fields[1].equalsIgnoreCase(assetName)) continue;
                if (fields[0].matches("(?i)[0-9a-f]{64}")) return fields[0];
                break;
            }
        }
        throw new IOException("Release checksum is missing or invalid for " + assetName);
    }
}
