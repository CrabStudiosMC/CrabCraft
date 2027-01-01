package crabcraft.net.crabUtilities.update;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.json.JSONObject;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;

public final class UpdateDownloaderRegressionTest {

    public static void main(String[] args) throws Exception {
        byte[] jar = "paper-update".getBytes(StandardCharsets.UTF_8);
        String checksum = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(jar));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/checksum", exchange -> respond(
                exchange,
                checksum + "  CrabUtilities.jar\n",
                "application/octet-stream"));
        server.createContext("/jar", exchange -> respond(
                exchange,
                jar,
                "application/octet-stream"));
        server.createContext("/mismatch", exchange -> respond(exchange,
                "0".repeat(64) + " *CrabUtilities.jar\n", "application/octet-stream"));
        server.createContext("/large", exchange -> respond(exchange, new byte[65537], "application/octet-stream"));
        server.start();

        var targetDir = Files.createTempDirectory("crabutilities-update-test");
        try (var client = new ReleaseClient("", "CrabUtilities regression test")) {
            check(UpdateService.updateDirectory(targetDir, "pending").equals(targetDir.resolve("pending")),
                    "ignored Paper's configured update folder");
            for (String unsafe : new String[]{"", "  ", ".", "pending/.."}) {
                try {
                    UpdateService.updateDirectory(targetDir, unsafe);
                    throw new AssertionError("staging in the live plugins folder was allowed");
                } catch (IOException expected) {
                    // A disabled or invalid update folder must leave the loaded plugin alone.
                }
            }
            check(SemVer.parse("0.0.0-SNAPSHOT.local") == null, "local builds can stage incompatible tagged releases");
            SemVer rc = SemVer.parse("v1.1.0-rc.10");
            check(rc.compareTo(SemVer.parse("1.1.0-rc.2")) > 0 && rc.compareTo(SemVer.parse("1.1")) < 0,
                    "prerelease ordering lost numeric or release precedence");
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            var release = new ReleaseInfo(
                    "v1.1.0",
                    SemVer.parse("v1.1.0"),
                    "CrabUtilities.jar",
                    baseUrl + "/jar",
                    baseUrl + "/checksum",
                    jar.length,
                    false);

            var manifest = new JSONObject("""
                    {"tag_name":"v1.1.0","assets":[
                        {"name":"CrabUtilities-Velocity.jar","url":"wrong-jar"},
                        {"name":"CrabUtilities.jar","url":"%s/jar","size":%d},
                        {"name":"SHA256SUMS.txt","url":"%s/checksum"}]}
                    """.formatted(baseUrl, jar.length, baseUrl));
            check(ReleaseClient.parseRelease(manifest, "CrabUtilities.jar").equals(release),
                    "platform-specific asset selection changed");
            var downloaded = UpdateService.download(client, release, targetDir, "CrabUtilities.jar");
            check(Arrays.equals(jar, Files.readAllBytes(downloaded)),
                    "the verified Paper update should be downloaded");
            for (String checksumPath : new String[]{"", "/mismatch", "/large", "/missing", "/checksum"}) {
                long size = checksumPath.equals("/checksum") ? jar.length - 1 : jar.length;
                var invalid = new ReleaseInfo(release.tag(), release.version(), release.jarAssetName(), release.jarUrl(),
                        checksumPath.isEmpty() ? null : baseUrl + checksumPath, size, false);
                try {
                    UpdateService.download(client, invalid, targetDir, "CrabUtilities.jar");
                    throw new AssertionError("Unverified update published for " + checksumPath);
                } catch (IOException expected) {
                    check(Arrays.equals(jar, Files.readAllBytes(downloaded)), "Bad update displaced prior release");
                }
            }
            try (var files = Files.list(targetDir)) {
                check(files.count() == 1, "Invalid update left partial files");
            }
        } finally {
            server.stop(0);
            Files.deleteIfExists(targetDir.resolve("CrabUtilities.jar"));
            Files.deleteIfExists(targetDir);
        }
    }

    private static void respond(HttpExchange exchange, String body, String expectedAccept)
            throws IOException {
        respond(exchange, body.getBytes(StandardCharsets.UTF_8), expectedAccept);
    }

    private static void respond(HttpExchange exchange, byte[] body, String expectedAccept)
            throws IOException {
        if (!expectedAccept.equals(exchange.getRequestHeaders().getFirst("Accept"))) {
            exchange.sendResponseHeaders(406, -1);
            exchange.close();
            return;
        }
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
