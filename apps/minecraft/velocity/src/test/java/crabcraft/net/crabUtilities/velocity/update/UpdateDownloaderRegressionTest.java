package crabcraft.net.crabUtilities.velocity.update;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import crabcraft.net.crabUtilities.update.ReleaseClient;
import crabcraft.net.crabUtilities.update.ReleaseInfo;
import crabcraft.net.crabUtilities.update.SemVer;
import crabcraft.net.crabUtilities.update.UpdateExceptions;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

public final class UpdateDownloaderRegressionTest {

    public static void main(String[] args) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var out = new JarOutputStream(bytes)) {
            for (String entry : new String[]{"velocity-plugin.json",
                    "crabcraft/net/crabUtilities/velocity/CrabUtilitiesVelocity.class"}) {
                out.putNextEntry(new JarEntry(entry));
                try (var in = UpdateDownloaderRegressionTest.class.getResourceAsStream("/" + entry)) {
                    in.transferTo(out);
                }
                out.closeEntry();
            }
        }
        byte[] jar = bytes.toByteArray();
        String checksum = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(jar));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/checksum", exchange -> respond(
                exchange,
                checksum + "  CrabUtilities-Velocity.jar\n",
                "application/octet-stream"));
        server.createContext("/jar", exchange -> respond(
                exchange,
                jar,
                "application/octet-stream"));
        server.start();

        var targetDir = Files.createTempDirectory("crabutilities-velocity-update-test");
        var live = targetDir.resolve("custom-name.jar");
        var staged = targetDir.resolve("custom-name.jar.staged");
        var metadata = targetDir.resolve("custom-name.jar.staged.sha256");
        try (var client = new ReleaseClient("", "CrabUtilities regression test")) {
            Files.writeString(live, "original");
            check(StagedUpdate.install(live, "1.0.0") == null, "no update should be a no-op");
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            var release = new ReleaseInfo(
                    "v1.1.0",
                    SemVer.parse("v1.1.0"),
                    "CrabUtilities-Velocity.jar",
                    baseUrl + "/jar",
                    baseUrl + "/checksum",
                    jar.length,
                    false);

            check(StagedUpdate.download(client, release, live).equals(staged), "stage beside the running JAR");
            check(Arrays.equals(jar, Files.readAllBytes(staged)), "stage the verified download");
            check(Files.readString(live).equals("original"), "download must leave the running JAR intact");

            expectRejected(live, "1.2.0");
            Files.writeString(staged, "modified", StandardOpenOption.APPEND);
            try {
                StagedUpdate.install(live, "1.0.0");
                throw new AssertionError("Modified staged JAR must fail checksum verification");
            } catch (UpdateExceptions.ChecksumMismatchException expected) {
                check(Files.readString(live).equals("original"), "checksum failure must preserve live JAR");
            }
            Files.write(staged, jar);
            Files.delete(metadata);
            expectRejected(live, "1.0.0");
            check(Files.readString(live).equals("original") && Files.exists(staged),
                    "failed installation must retain both files");

            StagedUpdate.download(client, release, live);
            try (var openJar = Files.newInputStream(live)) {
                check(release.version().equals(StagedUpdate.install(live, "1.0.0")), "install newer version");
                check(new String(openJar.readAllBytes(), StandardCharsets.UTF_8).equals("original"),
                        "existing handles must still read the old JAR");
                check(Arrays.equals(jar, Files.readAllBytes(live)), "next boot must see the new JAR");
            }
            check(!Files.exists(staged) && !Files.exists(metadata), "consume staged files on success");
        } finally {
            server.stop(0);
            Files.deleteIfExists(live);
            Files.deleteIfExists(staged);
            Files.deleteIfExists(metadata);
            Files.deleteIfExists(targetDir);
        }
    }

    private static void expectRejected(Path live, String version) throws Exception {
        try {
            StagedUpdate.install(live, version);
            throw new AssertionError("Expected invalid or stale update to be rejected");
        } catch (IOException expected) {
            // The live file must remain in place.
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
