package crabcraft.net.crabUtilities.jade;

import crabcraft.net.crabUtilities.jade.protocol.JadeProtocol.ClientSession;
import io.netty.channel.embedded.EmbeddedChannel;
import org.bukkit.event.player.PlayerQuitEvent.QuitReason;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

public final class JadeLifecycleRegressionTest {

    private JadeLifecycleRegressionTest() {
    }

    public static void main(String[] args) throws Exception {
        for (QuitReason reason : QuitReason.values()) {
            check(JadeIntegration.isReconfiguration(reason) == "RECONFIGURATION".equals(reason.name()),
                    "unexpected session preservation for " + reason);
        }
        reconfigurationPreservesValidatedConnections();
        liveReloadOnlyRestoresValidatedPlayers();
    }

    private static void reconfigurationPreservesValidatedConnections() {
        var listener = new JadeIntegration();
        var connection = new EmbeddedChannel();
        var reconnect = new EmbeddedChannel();
        var player = UUID.randomUUID();
        var translated = new ClientSession(777, true);
        var nativeSession = new ClientSession(779, true);
        var waiting = new ClientSession(777, false);
        listener.remember(connection, player, translated);
        check(listener.resume(reconnect, player) == null,
                "new connection inherited an old protocol");
        check(translated.equals(listener.resume(connection, player)), "lost translated protocol during reconfiguration");
        check(listener.resume(connection, player) == null, "a handshake was restored twice");
        listener.remember(connection, player, nativeSession);
        check(listener.resume(connection, UUID.randomUUID()) == null, "handshake crossed player identities");
        listener.remember(connection, player, nativeSession);
        var other = UUID.randomUUID();
        listener.remember(reconnect, other, waiting);
        check(nativeSession.equals(listener.resume(connection, player)), "a simultaneous reload lost another handshake");
        check(waiting.equals(listener.resume(reconnect, other)), "a pending protocol was lost or promoted to validated");
        listener.remember(connection, player, new ClientSession(-1, true));
        check(listener.resume(connection, player) == null, "restored an invalid protocol");
        connection.finishAndReleaseAll();
        reconnect.finishAndReleaseAll();
    }

    private static void liveReloadOnlyRestoresValidatedPlayers() throws Exception {
        String bootstrap = Files.readString(Path.of(
                "src/main/java/crabcraft/net/crabUtilities/jade/JadeBootstrap.java"));

        int enable = bootstrap.indexOf("public static synchronized boolean enable");
        int disable = bootstrap.indexOf("public static synchronized void disable");
        int restore = bootstrap.indexOf("INTEGRATION.restore(", enable);
        int pause = bootstrap.indexOf("INTEGRATION.pause(", disable);
        int shutdown = bootstrap.indexOf("JadeProtocol.shutdown();", disable);
        check(enable >= 0 && restore > enable && restore < disable && pause > disable && shutdown > pause,
                "Jade reload must pause before shutdown and restore after enabling");
        check(bootstrap.contains("static final JadeIntegration INTEGRATION"),
                "a reload must keep pending handshakes while a client is in configuration");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
