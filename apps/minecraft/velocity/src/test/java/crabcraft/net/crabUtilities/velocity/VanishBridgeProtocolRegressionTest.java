package crabcraft.net.crabUtilities.velocity;

import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.proxy.ProxyPingEvent;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.plugin.PluginManager;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.ChannelRegistrar;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerInfo;
import com.velocitypowered.api.proxy.server.ServerPing;
import com.velocitypowered.api.scheduler.ScheduledTask;
import com.velocitypowered.api.scheduler.Scheduler;
import crabcraft.net.crabUtilities.vanish.VanishBridgeProtocol;
import crabcraft.net.crabUtilities.velocity.messaging.MessageManager;
import net.kyori.adventure.text.Component;
import org.slf4j.Logger;

import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

final class VanishBridgeProtocolRegressionTest {

    public static void main(String[] args) throws IOException {
        validatesProtocol();
        waitsForMatchingAcknowledgementAndReplaysReady();
        ignoresStaleAcknowledgementsAfterToggleAndTransfer();
        preservesStateAcrossReconnectAndRestart();
        filtersPingSamplesAndCounts();
        guardsAutomaticVanishAndFailedSaves();
        blocksPrivateMessagesWhileVanished();
        checksSilentJoinHosts();
        announcesFirstVisibleBackendAndLeave();
        keepsUnacknowledgedAndVanishedLoginsPrivate();
    }

    private static void announcesFirstVisibleBackendAndLeave() throws IOException {
        for (boolean waitInLimbo : new boolean[]{false, true}) {
            try (Harness h = new Harness()) {
                ConnectionListener listener = h.listener();
                var limbo = h.new Backend("limbo");
                h.current = limbo;
                listener.onServerPostConnect(new ServerPostConnectEvent(h.player, null));
                if (waitInLimbo) {
                    h.runDelayedTasks();
                    // Even a repeated READY without a matching status must stay private.
                    h.message(limbo, VanishBridgeProtocol.ready());
                }
                check(h.notices.isEmpty() && h.discord.isEmpty(), "Limbo exposed an unconfirmed player");

                h.current = h.second;
                listener.onServerPostConnect(new ServerPostConnectEvent(h.player, limbo.server));
                h.message(limbo, limbo.lastPayload());
                check(h.notices.isEmpty() && h.discord.isEmpty(), "stale Limbo ACK caused a join");
                if (waitInLimbo) h.runDelayedTasks();
                h.message(h.second, h.second.lastPayload());
                h.message(h.second, h.second.lastPayload());
                check(h.notices.size() == 1 && h.discord.equals(List.of("Moderator joined the game")),
                        "first visible server must announce one join instead of a swap");

                if (!waitInLimbo) {
                    h.current = h.first;
                    listener.onServerPostConnect(new ServerPostConnectEvent(h.player, h.second.server));
                    h.message(h.first, h.first.lastPayload());
                    check(h.discord.getLast().equals("Moderator swapped to the survival server"),
                            "a later transfer did not announce a swap");
                }
                var disconnect = new DisconnectEvent(h.player, DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN);
                listener.onDisconnect(disconnect);
                listener.onDisconnect(disconnect);
                int expected = waitInLimbo ? 2 : 3;
                check(h.notices.size() == expected && h.discord.size() == expected
                                && h.discord.getLast().equals("Moderator left the game"),
                        "missing or duplicate leave after Limbo");
            }
        }
    }

    private static void keepsUnacknowledgedAndVanishedLoginsPrivate() throws IOException {
        for (boolean vanished : new boolean[]{false, true}) {
            try (Harness h = new Harness()) {
                ConnectionListener listener = h.listener();
                if (vanished) check(h.manager.setVanished(h.player, true), "vanish failed");
                listener.onServerPostConnect(new ServerPostConnectEvent(h.player, null));
                if (vanished) h.message(h.first, h.first.lastPayload());
                listener.onDisconnect(new DisconnectEvent(h.player, DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN));
                check(h.notices.isEmpty() && h.discord.isEmpty(), "hidden login produced a public message");
            }
        }
    }

    private static void blocksPrivateMessagesWhileVanished() throws IOException {
        try (Harness h = new Harness()) {
            var config = VelocityConfig.load(h.directory, h.plugin.getLogger());
            var messages = new MessageManager(new CrabUtilitiesVelocity(
                    h.plugin.getServer(), h.plugin.getLogger(), h.directory) {
                @Override public VanishManager getVanishManager() { return h.manager; }
                @Override public VelocityConfig getConfig() { return config; }
            });
            Component text = Component.text(UUID.randomUUID().toString());
            Component warning = config.messages().render("vanish.chat-blocked");
            h.manager.setVanished(h.player, true);
            check(!messages.sendToName(h.player, UUID.randomUUID().toString(), text),
                    "a direct private message succeeded in vanish");
            messages.reply(h.player, text);
            check(h.notices.equals(List.of(warning, warning)),
                    "private messages or replies reached target lookup before the vanish check");
            h.manager.setVanished(h.player, false);
            messages.reply(h.player, text);
            check(h.notices.getLast().equals(config.messages().render("private-messages.no-reply-target")),
                    "replies stayed blocked after leaving vanish");
        }
    }

    private static void checksSilentJoinHosts() {
        check(VelocityConfig.normaliseSilentJoinHost(" .. ").isEmpty(), "dot-only alias was retained");
        ProtocolVersion current = ProtocolVersion.MINECRAFT_26_4_1;
        String alias = "proxy.net?_id=foo&_o=Mods.CrabCraft.Net.%3A25565&flag";
        check(silentJoin(true, current, "Mods.CrabCraft.Net.", "Mods.CrabCraft.Net.?_id=foo"),
                "silent join hostname was not normalised");
        check(!silentJoin(false, current, "mods.crabcraft.net", "mods.crabcraft.net"),
                "the primary host granted vanish without permission");
        check(silentJoin(true, current, "proxy.net", alias),
                "the 26.4.1 SRV origin was lost during virtual host cleanup");
        check(silentJoin(true, ProtocolVersion.MINECRAFT_26_4, "proxy.net", "proxy.net?_o=mods.crabcraft.net:25565"),
                "the plain 26.4 SRV origin was ignored");
        check(silentJoin(true, current, "proxy.net", "proxy.net?%5Fo=mods%2Ecrabcraft.net%3A25565"),
                "percent-encoded origin properties were ignored");
        check(!silentJoin(false, current, "proxy.net", alias),
                "the SRV origin granted vanish without permission");
        check(!silentJoin(true, ProtocolVersion.MINECRAFT_26_3, "proxy.net", alias),
                "a pre-26.4 query was treated as an SRV origin");
        for (String raw : List.of("proxy.net", "proxy.net?_id=mods.crabcraft.net",
                "proxy.net?other=_o%3Dmods.crabcraft.net%3A25565",
                "proxy.net?_o=mods.crabcraft.net.invalid:25565", "proxy.net?_o=mods.crabcraft.net%2",
                "proxy.net?_o=mods.crabcraft.net", "proxy.net?_o=mods.crabcraft.net:0",
                "proxy.net?_o=mods.crabcraft.net:65536", "proxy.net?_o=mods.crabcraft.net:abc",
                "proxy.net?_o=mods.crabcraft.net:25565&_o=another.net:25565",
                "proxy.net?_o=mods.crabcraft.net:25565&other=" + "x".repeat(1024),
                "proxy.net\0?_o=mods.crabcraft.net:25565")) {
            check(!silentJoin(true, current, "proxy.net", raw), "unexpected silent join for " + raw);
        }
    }

    private static boolean silentJoin(boolean authorised, ProtocolVersion version, String primary, String raw) {
        Player player = stub(Player.class, (proxy, method, args) -> switch (method.getName()) {
            case "hasPermission" -> authorised && args[0].equals("crabutilities.vanish");
            case "getVirtualHost" -> Optional.of(InetSocketAddress.createUnresolved(primary, 25565));
            case "getRawVirtualHost" -> Optional.of(raw);
            case "getProtocolVersion" -> version;
            default -> throw new UnsupportedOperationException(method.getName());
        });
        return ConnectionListener.shouldJoinSilently(player,
                List.of(VelocityConfig.normaliseSilentJoinHost(" Mods.CrabCraft.Net. ")));
    }

    private static void validatesProtocol() {
        check(VanishBridgeProtocol.decode(VanishBridgeProtocol.ready()).ready(), "READY did not round-trip");
        for (boolean vanished : new boolean[]{false, true}) {
            VanishBridgeProtocol.Message decoded = VanishBridgeProtocol.decode(
                    VanishBridgeProtocol.status(Long.MAX_VALUE, vanished));
            check(!decoded.ready() && decoded.revision() == Long.MAX_VALUE && decoded.vanished() == vanished,
                    "state or revision did not round-trip");
        }
        rejects(null);
        rejects(new byte[]{2});
        rejects(new byte[]{1, 0});
        rejects(new byte[]{2, 2});
        rejects(new byte[]{2, 0, 0});
        rejects(new byte[]{2, 1});
        byte[] invalidBoolean = VanishBridgeProtocol.status(1, false);
        invalidBoolean[10] = 2;
        rejects(invalidBoolean);
        byte[] negativeRevision = VanishBridgeProtocol.status(1, false);
        negativeRevision[2] = (byte) 0xff;
        rejects(negativeRevision);
        byte[] extraByte = java.util.Arrays.copyOf(VanishBridgeProtocol.status(1, false), 12);
        rejects(extraByte);
        try {
            VanishBridgeProtocol.status(-1, true);
            throw new AssertionError("negative outbound revision was accepted");
        } catch (IllegalArgumentException expected) {
            // Expected.
        }
    }

    private static void waitsForMatchingAcknowledgementAndReplaysReady() throws IOException {
        try (Harness h = new Harness()) {
            check(!h.manager.isVisible(h.player), "unknown backend was public");
            // Paper can announce readiness before the proxy post-connect listener runs.
            h.message(h.first, VanishBridgeProtocol.ready());
            check(h.first.payloads.isEmpty(), "early READY bypassed initial automatic vanish processing");
            h.begin(h.first);
            byte[] current = h.first.lastPayload();
            h.message(h.first, VanishBridgeProtocol.status(revision(current) - 1, false));
            check(!h.manager.isVisible(h.player), "pre-session ACK exposed the player");
            h.message(h.first, VanishBridgeProtocol.ready());
            check(java.util.Arrays.equals(current, h.first.lastPayload()), "READY changed the desired revision");
            h.message(h.first, current);
            check(h.manager.isVisible(h.player), "matching visible ACK remained hidden");
            check(h.completions.equals(List.of(true)), "join completion did not use acknowledged state");
            h.message(h.first, current);
            check(h.completions.size() == 1, "duplicate ACK completed the join twice");
            PluginMessageEvent spoof = new PluginMessageEvent(h.player, h.first.connection,
                    MinecraftChannelIdentifier.from(VanishBridgeProtocol.CHANNEL), current);
            h.manager.onPluginMessage(spoof);
            check(!spoof.getResult().isAllowed(), "client plugin message was forwarded");
        }
    }

    private static void ignoresStaleAcknowledgementsAfterToggleAndTransfer() throws IOException {
        try (Harness h = new Harness()) {
            h.begin(h.first);
            byte[] visible = h.first.lastPayload();
            h.message(h.first, visible);
            check(h.manager.setVanished(h.player, true), "vanish did not save");
            byte[] hidden = h.first.lastPayload();
            check(!h.manager.isVisible(h.player), "vanish toggle waited for ACK before hiding public surfaces");
            h.message(h.first, visible);
            check(h.manager.isVanished(h.player) && !h.manager.isVisible(h.player), "stale ACK cleared vanish");
            h.message(h.first, VanishBridgeProtocol.status(revision(hidden), false));
            check(!h.manager.isVisible(h.player), "wrong-state ACK was accepted");
            check(h.manager.setVanished(h.player, false), "unvanish did not save");
            byte[] unhidden = h.first.lastPayload();
            check(!h.manager.isVisible(h.player), "unvanish exposed player before Paper applied state");
            h.message(h.first, hidden);
            check(!h.manager.isVanished(h.player) && !h.manager.isVisible(h.player), "stale vanish ACK was authoritative");
            h.message(h.first, unhidden);
            check(h.manager.isVisible(h.player), "unvanish ACK was not applied");
            h.current = h.second;
            check(!h.manager.isVisible(h.player), "player stayed public before the new backend ACK");
            h.begin(h.second);
            byte[] secondState = h.second.lastPayload();
            h.message(h.first, unhidden);
            h.message(h.second, unhidden);
            check(!h.manager.isVisible(h.player), "old backend or revision ACK exposed a transferred player");
            h.message(h.second, secondState);
            check(h.manager.isVisible(h.player), "current backend ACK did not expose visible player");
            h.current = h.first;
            h.begin(h.first);
            h.message(h.first, unhidden);
            check(!h.manager.isVisible(h.player), "returning to the same backend accepted an old ACK");
            h.message(h.first, h.first.lastPayload());
            check(h.manager.isVisible(h.player), "return hop failed to apply a fresh revision");
        }
    }

    private static void preservesStateAcrossReconnectAndRestart() throws IOException {
        try (Harness h = new Harness()) {
            h.begin(h.first);
            check(h.manager.setVanished(h.player, true), "vanish state did not save");
            h.manager.onDisconnect(new com.velocitypowered.api.event.connection.DisconnectEvent(
                    h.player, com.velocitypowered.api.event.connection.DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN));
            check(h.manager.isVanished(h.player), "disconnect forgot authoritative vanish state");
            h.begin(h.second);
            check(VanishBridgeProtocol.decode(h.second.lastPayload()).vanished(), "backend swap lost vanish");
            VanishManager restarted = new VanishManager(h.plugin);
            check(restarted.isVanished(h.player), "proxy restart lost saved vanish");
            restarted.beginSession(h.player, h.second.server, ignored -> { });
            check(VanishBridgeProtocol.decode(h.second.lastPayload()).vanished(), "reconnect did not restore vanish");
        }
    }

    private static void filtersPingSamplesAndCounts() throws IOException {
        try (Harness h = new Harness()) {
            h.begin(h.first);
            UUID decorativeId = UUID.randomUUID();
            check(h.ping(h.playerId, decorativeId).getOnline() == 0,
                    "unacknowledged player was included in ping count");
            h.message(h.first, h.first.lastPayload());
            ServerPing.Players visible = h.ping(UUID.randomUUID(), decorativeId);
            check(visible.getOnline() == 1 && visible.getMax() == 2, "one visible player should show 1/2");
            check(visible.getSample().size() == 2, "visible player was missing from hover");
            h.manager.setVanished(h.player, true);
            ServerPing.Players hidden = h.ping(UUID.randomUUID(), decorativeId);
            check(hidden.getSample().size() == 1 && hidden.getSample().getFirst().getId().equals(decorativeId),
                    "vanished player leaked through a hover line with a generated UUID");
            check(hidden.getOnline() == 0 && hidden.getMax() == 1, "vanished player affected the ping counts");
            h.online = false;
            ServerPing.Players players = h.ping(h.playerId, decorativeId);
            check(players.getOnline() == 0, "vanished player leaked into ping count");
            check(players.getSample().size() == 1 && players.getSample().getFirst().getId().equals(decorativeId),
                    "saved vanished player leaked from stale ping samples or decorative sample was removed");
        }
    }

    private static void guardsAutomaticVanishAndFailedSaves() throws IOException {
        try (Harness h = new Harness()) {
            h.begin(h.first);
            h.manager.applyVanish(h.player, h.first.server);
            check(!h.manager.isVanished(h.player), "hostname granted vanish to an unauthorised player");
            h.permissions.add("crabutilities.staffchat");
            h.manager.applyVanish(h.player, h.first.server);
            check(h.manager.isVanished(h.player), "existing moderator permission did not allow vanish");
            h.permissions.clear();
            h.permissions.add("crabutilities.vanish");
            check(VanishManager.canVanish(h.player), "explicit vanish permission was ignored");
            Path stateFile = h.directory.resolve("vanished-players.txt");
            Files.delete(stateFile);
            Files.createDirectory(stateFile);
            Files.writeString(stateFile.resolve("block-replacement"), "test");
            check(!h.manager.setVanished(h.player, false), "failed save was reported as successful");
            check(h.manager.isVanished(h.player), "failed save changed authoritative state");
        }
        try (Harness h = new Harness()) {
            h.permissions.add("crabutilities.staffchat");
            Path stateFile = h.directory.resolve("vanished-players.txt");
            Files.createDirectory(stateFile);
            Files.writeString(stateFile.resolve("block-replacement"), "test");
            check(!h.manager.applyVanish(h.player, h.first.server),
                    "automatic vanish save failure did not tell the connection listener to disconnect");
            check(h.first.payloads.isEmpty() && !h.manager.isVisible(h.player),
                    "failed automatic vanish sent a visible state before disconnect");
        }
    }

    private static long revision(byte[] payload) {
        return VanishBridgeProtocol.decode(payload).revision();
    }

    private static void rejects(byte[] payload) {
        try {
            VanishBridgeProtocol.decode(payload);
            throw new AssertionError("malformed vanish payload was accepted");
        } catch (IllegalArgumentException expected) {
            // Expected.
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    @SuppressWarnings("unchecked")
    private static <T> T stub(Class<T> type, InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            if (method.getName().equals("equals")) return proxy == args[0];
            if (method.getName().equals("hashCode")) return System.identityHashCode(proxy);
            if (method.getName().equals("toString")) return type.getSimpleName() + " test stub";
            return handler.invoke(proxy, method, args);
        });
    }

    private static final class Harness implements AutoCloseable {
        private final Path directory = Files.createTempDirectory("crabcraft-vanish-test-");
        private final UUID playerId = UUID.randomUUID();
        private final Set<String> permissions = new HashSet<>();
        private final List<Boolean> completions = new ArrayList<>();
        private final List<String> discord = new ArrayList<>();
        private final List<Runnable> delayedTasks = new ArrayList<>();
        private final List<Component> notices = new ArrayList<>();
        private final Player player;
        private final CrabUtilitiesVelocity plugin;
        private final VanishManager manager;
        private final Backend first;
        private final Backend second;
        private Backend current;
        private boolean online = true;

        private Harness() throws IOException {
            player = stub(Player.class, (proxy, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> playerId;
                case "getUsername" -> "Moderator";
                case "isActive" -> online;
                case "sendMessage" -> { notices.add((Component) args[0]); yield null; }
                case "getCurrentServer" -> Optional.ofNullable(current).map(backend -> backend.connection);
                case "hasPermission" -> permissions.contains(args[0]);
                default -> throw new UnsupportedOperationException(method.getName());
            });
            first = new Backend("survival");
            second = new Backend("creative");
            current = first;
            Scheduler scheduler = stub(Scheduler.class, (proxy, method, args) -> {
                if (!method.getName().equals("buildTask")) throw new UnsupportedOperationException(method.getName());
                Runnable task = (Runnable) args[1];
                boolean[] delayed = {false};
                return stub(Scheduler.TaskBuilder.class, (builder, builderMethod, builderArgs) -> {
                    if (builderMethod.getName().equals("schedule")) {
                        if (delayed[0]) delayedTasks.add(task);
                        else task.run();
                        return stub(ScheduledTask.class, (ignored, ignoredMethod, ignoredArgs) -> null);
                    }
                    if (builderMethod.getName().equals("delay") || builderMethod.getName().equals("repeat")) {
                        delayed[0] = true;
                        return builder;
                    }
                    throw new UnsupportedOperationException(builderMethod.getName());
                });
            });
            ProxyServer proxyServer = stub(ProxyServer.class, (proxy, method, args) -> switch (method.getName()) {
                case "getScheduler" -> scheduler;
                case "getPluginManager" -> stub(PluginManager.class, (p, m, a) -> false);
                case "getChannelRegistrar" -> stub(ChannelRegistrar.class, (p, m, a) -> null);
                case "getAllPlayers" -> online ? List.of(player) : List.of();
                case "getPlayer" -> online && (playerId.equals(args[0]) || player.getUsername().equals(args[0]))
                        ? Optional.of(player) : Optional.empty();
                default -> throw new UnsupportedOperationException(method.getName());
            });
            plugin = new CrabUtilitiesVelocity(proxyServer, stub(Logger.class, (proxy, method, args) -> null), directory);
            manager = new VanishManager(plugin);
        }

        private void runDelayedTasks() {
            var tasks = List.copyOf(delayedTasks);
            delayedTasks.clear();
            tasks.forEach(Runnable::run);
        }

        private ConnectionListener listener() throws IOException {
            var config = VelocityConfig.load(directory, plugin.getLogger());
            var nicknames = new NicknameCache();
            nicknames.setNickname(playerId, "");
            var webhook = new DiscordWebhook("", plugin.getLogger()) {
                @Override public void send(String message) { discord.add(message); }
            };
            return new ConnectionListener(new CrabUtilitiesVelocity(plugin.getServer(), plugin.getLogger(), directory) {
                @Override public VanishManager getVanishManager() { return manager; }
                @Override public VelocityConfig getConfig() { return config; }
                @Override public NicknameCache getNicknameCache() { return nicknames; }
                @Override public DiscordWebhook getDiscordWebhook() { return webhook; }
                @Override public boolean runDatabaseTask(String name, Runnable task) { return false; }
            });
        }

        private void begin(Backend backend) {
            current = backend;
            manager.beginSession(player, backend.server, completions::add);
        }

        private void message(Backend backend, byte[] payload) {
            manager.onPluginMessage(new PluginMessageEvent(backend.connection, player,
                    MinecraftChannelIdentifier.from(VanishBridgeProtocol.CHANNEL), payload));
        }

        private ServerPing.Players ping(UUID sampleId, UUID decorativeId) {
            ServerPing ping = ServerPing.builder()
                    .version(new ServerPing.Version(999, "test"))
                    .description(Component.text("test"))
                    .maximumPlayers(2).onlinePlayers(1)
                    .samplePlayers(new ServerPing.SamplePlayer(player.getUsername(), sampleId),
                            new ServerPing.SamplePlayer("Welcome", decorativeId)).build();
            ProxyPingEvent event = new ProxyPingEvent(player, ping);
            manager.onProxyPing(event);
            return event.getPing().getPlayers().orElseThrow();
        }

        @Override
        public void close() throws IOException {
            try (var files = Files.walk(directory)) {
                for (Path path : files.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }

        private final class Backend {
            private final RegisteredServer server;
            private final ServerConnection connection;
            private final List<byte[]> payloads = new ArrayList<>();

            private Backend(String name) {
                ServerInfo info = new ServerInfo(name, new InetSocketAddress("localhost", 25565));
                server = stub(RegisteredServer.class, (proxy, method, args) -> switch (method.getName()) {
                    case "getServerInfo" -> info;
                    case "getPlayersConnected" -> current == this && online ? List.of(player) : List.of();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
                connection = stub(ServerConnection.class, (proxy, method, args) -> switch (method.getName()) {
                    case "getServer" -> server;
                    case "getPlayer" -> player;
                    case "sendPluginMessage" -> {
                        payloads.add(((byte[]) args[1]).clone());
                        yield true;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                });
            }

            private byte[] lastPayload() {
                return payloads.getLast();
            }
        }
    }
}
