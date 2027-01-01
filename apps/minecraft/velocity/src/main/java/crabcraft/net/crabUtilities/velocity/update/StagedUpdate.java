package crabcraft.net.crabUtilities.velocity.update;

import crabcraft.net.crabUtilities.update.ReleaseClient;
import crabcraft.net.crabUtilities.update.ReleaseInfo;
import crabcraft.net.crabUtilities.update.SemVer;
import crabcraft.net.crabUtilities.update.UpdateExceptions;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.jar.JarFile;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

final class StagedUpdate {
    private StagedUpdate() {}

    static Path download(ReleaseClient client, ReleaseInfo release, Path live)
            throws IOException, InterruptedException, NoSuchAlgorithmException {
        return client.download(release, live.getParent(), (part, checksum) -> publish(live, part, release.version(), checksum));
    }

    // Serialize only local publication and installation, even across service reloads.
    private static synchronized Path publish(Path live, Path part, SemVer version, String checksum)
            throws IOException {
        Path staged = live.resolveSibling(live.getFileName() + ".staged");
        Path metadata = staged.resolveSibling(staged.getFileName() + ".sha256");
        Path temp = Files.createTempFile(live.getParent(), ".crabutilities-", ".sha256.part");
        try {
            Files.writeString(temp, checksum + " " + version);
            Files.move(part, staged, ATOMIC_MOVE, REPLACE_EXISTING);
            Files.move(temp, metadata, ATOMIC_MOVE, REPLACE_EXISTING);
            return staged;
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    static synchronized SemVer install(Path live, String runningVersion)
            throws IOException, NoSuchAlgorithmException {
        Path staged = live.resolveSibling(live.getFileName() + ".staged");
        if (Files.notExists(staged, LinkOption.NOFOLLOW_LINKS)) return null;

        Path metadata = staged.resolveSibling(staged.getFileName() + ".sha256");
        if (!Files.isRegularFile(staged, LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(metadata, LinkOption.NOFOLLOW_LINKS)
                || Files.size(metadata) > 1024 || Files.size(staged) > ReleaseClient.MAX_UPDATE_BYTES) {
            throw new IOException("Invalid staged update or missing verification data for " + staged);
        }

        String[] fields = Files.readString(metadata).split(" ", 2);
        SemVer version = fields.length == 2 ? SemVer.parse(fields[1]) : null;
        SemVer current = SemVer.parse(runningVersion);
        if (version == null || current == null || version.compareTo(current) <= 0) {
            throw new IOException("Staged version must be newer than " + runningVersion);
        }

        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        try (var input = new DigestInputStream(Files.newInputStream(staged), sha)) {
            input.transferTo(OutputStream.nullOutputStream());
        }
        if (!HexFormat.of().formatHex(sha.digest()).equals(fields[0])) {
            throw new UpdateExceptions.ChecksumMismatchException("SHA-256 mismatch for " + staged);
        }
        try (JarFile jar = new JarFile(staged.toFile())) {
            if (jar.getEntry("velocity-plugin.json") == null
                    || jar.getEntry("crabcraft/net/crabUtilities/velocity/CrabUtilitiesVelocity.class") == null) {
                throw new IOException("Expected a CrabUtilities Velocity JAR at " + staged);
            }
        }

        // Never delete the running JAR first or fall back to a non-atomic copy.
        Files.move(staged, live, ATOMIC_MOVE, REPLACE_EXISTING);
        try {
            Files.deleteIfExists(metadata);
        } catch (IOException ignored) {
            // A leftover checksum is inert without the staged JAR.
        }
        return version;
    }
}
