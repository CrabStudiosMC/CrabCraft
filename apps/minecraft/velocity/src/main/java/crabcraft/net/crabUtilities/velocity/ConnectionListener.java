package crabcraft.net.crabUtilities.velocity;

import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.LoginEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;

import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

public class ConnectionListener {

    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    private static final int MAX_INTENTION_HOST_LENGTH = 1024;
    private static final Pattern SRV_ORIGIN = Pattern.compile("([^\\s:/?#@&]+):([0-9]{1,5})");
    private static final int MAX_JADE_HANDSHAKE_SIZE = 256;
    private static final MinecraftChannelIdentifier JADE_CLIENT_HANDSHAKE =
            MinecraftChannelIdentifier.from("jade:client_handshake");
    // The backend needs the pre-translation protocol to encode Jade's embedded registry IDs.
    private static final MinecraftChannelIdentifier CLIENT_PROTOCOL =
            MinecraftChannelIdentifier.from("crabcraft:client_protocol");

    // A proxy login spans all backend connections until DisconnectEvent.
    private static final class Login {
        final CompletableFuture<Boolean> ready;
        final boolean silentJoin;
        String lastConfirmedServer;
        String lastPublicServer;

        Login(CompletableFuture<Boolean> ready, boolean silentJoin) {
            this.ready = ready;
            this.silentJoin = silentJoin;
        }
    }

    private final CrabUtilitiesVelocity plugin;
    private final LuckPermsAltGroups altGroups;
    private final Map<Player, Login> logins = new ConcurrentHashMap<>();
    private final Set<Player> pendingSilentJoins = ConcurrentHashMap.newKeySet();
    private final Set<UUID> nicknameSeeds = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<UUID, byte[]> jadeHandshakes = new ConcurrentHashMap<>();

    public ConnectionListener(CrabUtilitiesVelocity plugin) {
        this.plugin = plugin;
        this.altGroups = connectAltGroups(plugin);
        plugin.getServer().getChannelRegistrar().register(JADE_CLIENT_HANDSHAKE, CLIENT_PROTOCOL);
    }

    private static LuckPermsAltGroups connectAltGroups(CrabUtilitiesVelocity plugin) {
        if (!plugin.getServer().getPluginManager().isLoaded("luckperms")) {
            plugin.getLogger().info("LuckPerms is absent. Alt group synchronisation is disabled.");
            return null;
        }
        try {
            var groups = new LuckPermsAltGroups(plugin.getLogger());
            plugin.getLogger().info("LuckPerms API connected.");
            return groups;
        } catch (IllegalStateException | LinkageError error) {
            plugin.getLogger().warn("LuckPerms is unavailable. Alt group synchronisation is disabled.", error);
            return null;
        }
    }

    @Subscribe(order = PostOrder.EARLY)
    public void onPluginMessage(PluginMessageEvent event) {
        if (CLIENT_PROTOCOL.equals(event.getIdentifier())) {
            event.setResult(PluginMessageEvent.ForwardResult.handled());
            return;
        }
        if (!JADE_CLIENT_HANDSHAKE.equals(event.getIdentifier())
                || !(event.getSource() instanceof Player player)
                || !(event.getTarget() instanceof ServerConnection connection)) {
            return;
        }

        if (!sendClientProtocol(player, connection)) {
            event.setResult(PluginMessageEvent.ForwardResult.handled());
            return;
        }
        event.setResult(PluginMessageEvent.ForwardResult.forward());
        byte[] data = event.getData();
        if (data.length <= MAX_JADE_HANDSHAKE_SIZE) {
            jadeHandshakes.put(player.getUniqueId(), data);
        }
    }

    @Subscribe(order = PostOrder.EARLY)
    public void onLogin(LoginEvent event) {
        if (!event.getResult().isAllowed()) return;
        Player player = event.getPlayer();
        String uuid = player.getUniqueId().toString();
        if (shouldJoinSilently(player, plugin.getConfig().getSilentJoinHosts())) {
            pendingSilentJoins.add(player);
        } else {
            pendingSilentJoins.remove(player);
        }

        // Warm the player's settings (Postgres -> cache + Redis hash) so the
        // backend sees them on join and proxy features (message DND) can read them.
        var settingsService = plugin.getPlayerSettingsService();
        if (settingsService != null) {
            settingsService.onLogin(player.getUniqueId());
        }

        // Seed the authoritative nickname from PostgreSQL into the proxy
        // cache so backends receive the same database-backed display name.
        ensureNicknameSeed(player);

        if (altGroups == null) return;
        UUID playerId = player.getUniqueId();
        plugin.runDatabaseTask("alt-status-check", () -> {
            var altQueryService = plugin.getAltQueryService();
            if (altQueryService == null) return;

            boolean isAlt = altQueryService.isAlt(uuid);

            if (isPlayerActive(playerId)) {
                altGroups.sync(player, isAlt);
            }
        });
    }

    @Subscribe
    public void onServerPostConnect(ServerPostConnectEvent event) {
        Player player = event.getPlayer();
        RegisteredServer previousServer = event.getPreviousServer();

        ServerConnection currentConnection = player.getCurrentServer().orElse(null);
        if (currentConnection == null || !player.isActive()) return;
        RegisteredServer currentServer = currentConnection.getServer();

        if (previousServer != null) {
            byte[] handshake = jadeHandshakes.get(player.getUniqueId());
            if (handshake != null) {
                if (sendClientProtocol(player, currentConnection)
                        && !currentConnection.sendPluginMessage(JADE_CLIENT_HANDSHAKE, handshake)) {
                    plugin.getLogger().warn("Could not replay Jade handshake for {} to {}",
                            player.getUsername(), currentServer.getServerInfo().getName());
                }
            }
        }

        // Publish cached nickname state immediately. Unknown state must not be
        // sent as a clear while its Redis/database seed is still in flight.
        if (plugin.getNicknameCache().isLoaded(player.getUniqueId())) {
            publishNicknameToBackends(player);
        } else {
            ensureNicknameSeed(player);
        }

        // A failed fallback (e.g. an SMP whitelist rejection) can leave previousServer
        // null even though the player is still on the same proxy connection.
        Login login = logins.computeIfAbsent(player, p -> startLogin(p, currentServer));
        plugin.getVanishManager().beginSession(player, currentServer, visible ->
                login.ready.thenAccept(first ->
                        announceConnection(login, player, currentConnection, previousServer, first, visible)));
    }

    private Login startLogin(Player player, RegisteredServer server) {
        boolean silentJoin = pendingSilentJoins.remove(player);
        if (silentJoin) {
            plugin.getVanishManager().applyVanish(player, server);
        }
        var firstJoin = new CompletableFuture<Boolean>();
        var ready = firstJoin.thenCombine(nicknameReady(player), (first, ignored) -> first);
        boolean recordPlayer = !isIgnored(server.getServerInfo().getName());
        if (!plugin.runDatabaseTask("login-history", () -> {
            firstJoin.complete(plugin.getPgWriter().recordMcLogin(player.getUniqueId().toString(),
                    player.getUsername(), player.getRemoteAddress().getAddress().getHostAddress()));
            plugin.getModeration().deliverWarnings(player);
            if (recordPlayer && player.isActive()) recordJoin(player);
        })) firstJoin.complete(false);
        return new Login(ready, silentJoin);
    }

    private void announceConnection(Login login, Player player, ServerConnection connection,
                                    RegisteredServer previousServer, boolean firstJoin, boolean visible) {
        String current = connection.getServer().getServerInfo().getName();
        synchronized (login) {
            // Login history and nickname loading can finish after another hop or disconnect.
            if (logins.get(player) != login || !player.isActive()
                    || player.getCurrentServer().orElse(null) != connection
                    || isIgnored(current)) return;

            // Keep hidden transfers out of the public join, swap and leave history.
            String previous = login.lastConfirmedServer;
            login.lastConfirmedServer = current;
            if (!visible) {
                if (plugin.getVanishManager().isVanished(player) && !current.equalsIgnoreCase(previous)) {
                    notifyModerators(player, previous == null ? "silent-join" : "silent-swap", current);
                }
                return;
            }
            if (login.silentJoin || !plugin.getVanishManager().isVisible(player)) return;
            if (previousServer != null && isIgnored(previousServer.getServerInfo().getName())) return;

            // A round trip through an unacknowledged backend is invisible to chat.
            if (current.equalsIgnoreCase(login.lastPublicServer)) return;
            if (login.lastPublicServer == null) {
                broadcastJoin(player, firstJoin);
            } else {
                broadcastSwap(player, current);
            }
            login.lastPublicServer = current;
        }
    }

    @Subscribe(order = PostOrder.EARLY)
    public void onDisconnect(DisconnectEvent event) {
        Player player = event.getPlayer();
        jadeHandshakes.remove(player.getUniqueId());
        pendingSilentJoins.remove(player);

        var settingsService = plugin.getPlayerSettingsService();
        if (settingsService != null) {
            settingsService.onDisconnect(player.getUniqueId());
        }

        Login login = logins.remove(player);
        if (login == null) return;
        RegisteredServer lastServer = player.getCurrentServer()
                .map(conn -> conn.getServer())
                .orElse(null);

        if (lastServer != null && isIgnored(lastServer.getServerInfo().getName())) return;

        synchronized (login) {
            if (login.lastConfirmedServer == null) return;
            if (plugin.getVanishManager().isVanished(player)) {
                notifyModerators(player, "silent-leave", login.lastConfirmedServer);
                return;
            }
            if (login.silentJoin || login.lastPublicServer == null || !plugin.getVanishManager().isVisible(player)) return;
        }

        Component displayName = plugin.getNicknameCache().displayName(player);
        Component message = plugin.getConfig().messages().render("join-leave-messages.leave",
                Placeholder.component("name", displayName),
                Placeholder.unparsed("username", player.getUsername())
        );
        broadcast(message);

        String discordMsg = formatDiscord(plugin.getConfig().getDiscordLeaveFormat(), player, null);
        plugin.getDiscordWebhook().send(discordMsg);
    }

    public void shutdown() {
        logins.clear();
        jadeHandshakes.clear();
        nicknameSeeds.clear();
        pendingSilentJoins.clear();
        plugin.getServer().getChannelRegistrar().unregister(JADE_CLIENT_HANDSHAKE, CLIENT_PROTOCOL);
    }

    private boolean sendClientProtocol(Player player, ServerConnection connection) {
        boolean sent = connection.sendPluginMessage(
                CLIENT_PROTOCOL,
                encodeClientProtocol(player.getProtocolVersion().getProtocol()));
        if (!sent) {
            plugin.getLogger().warn("Could not send client protocol for {} to {}",
                    player.getUsername(), connection.getServer().getServerInfo().getName());
        }
        return sent;
    }

    static byte[] encodeClientProtocol(int protocol) {
        return ByteBuffer.allocate(Integer.BYTES).putInt(protocol).array();
    }

    private CompletableFuture<Void> nicknameReady(Player player) {
        if (plugin.getNicknameCache().isLoaded(player.getUniqueId())) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<Void> pending = plugin.getPendingJoinManager().register(player.getUniqueId());
        ensureNicknameSeed(player);
        return pending.completeOnTimeout(null, 2, TimeUnit.SECONDS);
    }

    private void broadcastSwap(Player player, String currentServerName) {
        Component displayName = plugin.getNicknameCache().displayName(player);
        Component message = plugin.getConfig().messages().render("join-leave-messages.swap",
                Placeholder.component("name", displayName),
                Placeholder.unparsed("username", player.getUsername()),
                Placeholder.unparsed("server", currentServerName)
        );
        broadcast(message);

        String discordMsg = formatDiscord(
                plugin.getConfig().getDiscordSwapFormat(), player, currentServerName);
        plugin.getDiscordWebhook().send(discordMsg);
    }

    private void notifyModerators(Player player, String event, String server) {
        Component message = plugin.getConfig().messages().render("join-leave-messages." + event,
                Placeholder.component("name", plugin.getNicknameCache().displayName(player)),
                Placeholder.unparsed("username", player.getUsername()),
                Placeholder.unparsed("server", server));
        for (Player viewer : plugin.getServer().getAllPlayers()) {
            if (!viewer.getUniqueId().equals(player.getUniqueId()) && viewer.isActive()
                    && VanishManager.canSeeVanished(viewer)) {
                viewer.sendMessage(message);
            }
        }
    }

    private void broadcastJoin(Player player, boolean firstJoin) {
        Component displayName = plugin.getNicknameCache().displayName(player);
        String inGameFormat = firstJoin
                ? plugin.getConfig().getFirstJoinFormat()
                : plugin.getConfig().messages().get("join-leave-messages.join");
        Component message = MINI_MESSAGE.deserialize(inGameFormat,
                Placeholder.component("name", displayName),
                Placeholder.unparsed("username", player.getUsername())
        );
        broadcast(message);

        String discordFormat = firstJoin
                ? plugin.getConfig().getDiscordFirstJoinFormat()
                : plugin.getConfig().getDiscordJoinFormat();
        String discordMsg = formatDiscord(discordFormat, player, null);
        plugin.getDiscordWebhook().send(discordMsg);
    }

    private void recordJoin(Player player) {
        String playerUuid = player.getUniqueId().toString();
        String playerName = player.getUsername();
        // Update player info in PostgreSQL (also sets last_mc_login_at).
        boolean leaderboardReactivated = plugin.getPgWriter()
                .upsertPlayer(playerUuid, playerName);
        if (leaderboardReactivated && plugin.getAwardDbWriter() != null) {
            plugin.getAwardDbWriter().recomputeAllMedals();
            plugin.getLogger().info(
                    "Restored leaderboard eligibility after login for {}", playerName);
        }
        plugin.getPgWriter().upsertAltUsername(playerUuid, playerName);
    }

    private String formatDiscord(String template, Player player, String serverName) {
        String name = plugin.getNicknameCache().plainDisplayName(player);
        return DiscordWebhook.format(template, serverName == null
                ? Map.of("name", name, "username", player.getUsername())
                : Map.of("name", name, "username", player.getUsername(), "server", serverName));
    }

    private void ensureNicknameSeed(Player player) {
        UUID id = player.getUniqueId();
        if (plugin.getNicknameCache().isLoaded(id)) {
            plugin.getPendingJoinManager().complete(id);
            return;
        }
        if (!nicknameSeeds.add(id)) return;

        boolean queued = plugin.runDatabaseTask("nickname-seed", () -> {
            try {
                seedNickname(player);
            } finally {
                finishNicknameSeed(player);
            }
        });
        if (!queued) {
            nicknameSeeds.remove(id);
            plugin.getPendingJoinManager().complete(id);
        }
    }

    private void finishNicknameSeed(Player seededPlayer) {
        UUID id = seededPlayer.getUniqueId();
        nicknameSeeds.remove(id);

        Player currentPlayer = plugin.getServer().getPlayer(id)
                .filter(Player::isActive)
                .orElse(null);
        if (currentPlayer != null
                && currentPlayer != seededPlayer
                && !plugin.getNicknameCache().isLoaded(id)) {
            ensureNicknameSeed(currentPlayer);
            return;
        }
        plugin.getPendingJoinManager().complete(id);
    }

    private void seedNickname(Player player) {
        if (!player.isActive()) return;

        UUID id = player.getUniqueId();
        NicknameCache cache = plugin.getNicknameCache();
        NicknameCache.Snapshot started = cache.beginLoad(id);
        try {
            if (started.loaded()) {
                publishNickname(id, started);
                return;
            }

            var result = plugin.getPgWriter().loadRawNickname(id.toString());
            if (!player.isActive()) return;
            if (commitNicknameLoad(cache, id, started.version(), result)) {
                publishNicknameToBackends(player);
                return;
            }

            // A database outage must not clear the last known Redis nickname.
            NicknameListener listener = plugin.getNicknameListener();
            if (listener != null && result.status()
                    == crabcraft.net.crabUtilities.velocity.db.PostgresStatsWriter.NicknameLoadStatus.FAILED) {
                String redisRaw = listener.loadRawNickname(id);
                if (redisRaw != null && player.isActive()) {
                    cache.commitIfVersion(id, started.version(), redisRaw);
                }
            }
        } finally {
            if (!player.isActive() && !started.loaded()) {
                cache.discardIfUnloadedVersion(id, started.version());
            }
        }
    }

    private void publishNicknameToBackends(Player player) {
        UUID id = player.getUniqueId();
        NicknameCache.Snapshot snapshot = plugin.getNicknameCache().snapshot(id);
        if (snapshot.loaded()) publishNickname(id, snapshot);
    }

    private void publishNickname(UUID uuid, NicknameCache.Snapshot snapshot) {
        NicknameListener listener = plugin.getNicknameListener();
        if (listener != null) {
            listener.publishNickname(uuid, snapshot.rawNickname(), snapshot.version());
        }
    }

    static boolean commitNicknameLoad(NicknameCache cache, UUID id, long expectedVersion,
                                      crabcraft.net.crabUtilities.velocity.db.PostgresStatsWriter.NicknameLoadResult result) {
        return switch (result.status()) {
            case FOUND -> cache.commitIfVersion(id, expectedVersion, result.rawNickname());
            case ABSENT -> cache.commitIfVersion(id, expectedVersion, "");
            case FAILED -> false;
        };
    }

    private boolean isIgnored(String serverName) {
        return plugin.getConfig().getIgnoredServers().contains(serverName.toLowerCase());
    }

    static boolean shouldJoinSilently(Player player, List<String> silentHosts) {
        // Both host names are supplied by the client and only select a mode for authorised staff.
        if (!VanishManager.canVanish(player) || silentHosts == null || silentHosts.isEmpty()) return false;
        String primary = player.getVirtualHost().map(InetSocketAddress::getHostString).orElse("");
        if (primary.isBlank()) return false;
        if (isSilentJoinHost(primary, silentHosts)) return true;
        return player.getProtocolVersion().compareTo(ProtocolVersion.MINECRAFT_26_4) >= 0
                && isSilentJoinHost(srvOriginHost(player.getRawVirtualHost().orElse("")), silentHosts);
    }

    private static String srvOriginHost(String raw) {
        // Since 26.4, SRV joins send the resolved host first. Velocity strips the
        // query from getVirtualHost(), leaving the original alias only in _o.
        int nul = raw.indexOf('\0');
        if (nul >= 0) raw = raw.substring(0, nul);
        int query = raw.indexOf('?');
        if (query <= 0 || raw.length() > MAX_INTENTION_HOST_LENGTH) return null;
        String origin = null;
        try {
            for (String property : raw.substring(query + 1).split("&")) {
                int equals = property.indexOf('=');
                String key = equals < 0 ? property : property.substring(0, equals);
                if (!"_o".equals(URLDecoder.decode(key, StandardCharsets.UTF_8))) continue;
                if (equals < 0 || origin != null) return null;
                origin = URLDecoder.decode(property.substring(equals + 1), StandardCharsets.UTF_8);
            }
        } catch (IllegalArgumentException malformedEscape) {
            return null;
        }
        if (origin == null) return null;
        var match = SRV_ORIGIN.matcher(origin);
        if (!match.matches()) return null;
        int port = Integer.parseInt(match.group(2));
        return port > 0 && port <= 65535 ? match.group(1) : null;
    }

    static boolean isSilentJoinHost(String host, List<String> silentHosts) {
        String normalised = VelocityConfig.normaliseSilentJoinHost(host);
        return !normalised.isEmpty() && silentHosts != null && silentHosts.contains(normalised);
    }

    private boolean isPlayerActive(UUID playerId) {
        return plugin.getServer().getPlayer(playerId)
                .map(Player::isActive)
                .orElse(false);
    }

    private void broadcast(Component message) {
        for (Player p : plugin.getServer().getAllPlayers()) {
            p.sendMessage(message);
        }
    }
}
