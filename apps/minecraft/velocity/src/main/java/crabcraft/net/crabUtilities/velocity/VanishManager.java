package crabcraft.net.crabUtilities.velocity;

import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.proxy.ProxyPingEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerPing;
import com.velocitypowered.api.scheduler.ScheduledTask;
import crabcraft.net.crabUtilities.vanish.VanishBridgeProtocol;
import crabcraft.net.crabUtilities.velocity.staffchat.StaffChatManager;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/** Owns network-wide vanish state and waits for each backend to apply it before public exposure. */
public final class VanishManager {

    public static final String PERMISSION = "crabutilities.vanish";
    private static final MinecraftChannelIdentifier CHANNEL =
            MinecraftChannelIdentifier.from(VanishBridgeProtocol.CHANNEL);

    private final CrabUtilitiesVelocity plugin;
    // Ping samples use UUIDs, but only the current proxy login owns its vanish state.
    private final ConcurrentHashMap<UUID, Vanish> vanishedPlayers = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Player, Session> sessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Player, PendingSession> pendingSessions = new ConcurrentHashMap<>();
    private final AtomicLong revision = new AtomicLong();
    private ScheduledTask retryTask;

    public VanishManager(CrabUtilitiesVelocity plugin) {
        this.plugin = plugin;
    }

    public void start() {
        plugin.getServer().getChannelRegistrar().register(CHANNEL);
        plugin.getServer().getEventManager().register(plugin, this);
        VanishCommand.register(plugin);
        retryTask = plugin.getServer().getScheduler().buildTask(plugin, this::retryUnacknowledged)
                .repeat(Duration.ofSeconds(1)).schedule();
    }

    public void shutdown() {
        if (retryTask != null) retryTask.cancel();
        plugin.getServer().getEventManager().unregisterListener(plugin, this);
        plugin.getServer().getChannelRegistrar().unregister(CHANNEL);
        vanishedPlayers.clear();
        sessions.clear();
        pendingSessions.clear();
    }

    public static boolean canVanish(Player player) {
        return player.hasPermission(PERMISSION) || player.hasPermission(StaffChatManager.PERMISSION);
    }

    // Match PaperVanishManager: permission to hide yourself does not reveal other staff.
    static boolean canSeeVanished(Player player) {
        return player.hasPermission("crabutilities.vanish.see") || player.hasPermission(StaffChatManager.PERMISSION);
    }

    public boolean isVanished(Player player) {
        Vanish vanish = vanishedPlayers.get(player.getUniqueId());
        return vanish != null && vanish.owner == player;
    }

    public boolean canReplyToVanished(Player sender, Player target) {
        Vanish vanish = vanishedPlayers.get(target.getUniqueId());
        return vanish != null && vanish.owner == target && vanish.recipients.get(sender.getUniqueId()) == sender;
    }

    public void recordPrivateMessage(Player sender, Player recipient) {
        Vanish vanish = vanishedPlayers.get(sender.getUniqueId());
        if (vanish != null && vanish.owner == sender) {
            vanish.recipients.put(recipient.getUniqueId(), recipient);
        }
    }

    public synchronized void setVanished(Player player, boolean vanished) {
        if (isVanished(player) == vanished) return;
        if (vanished) vanishedPlayers.put(player.getUniqueId(), new Vanish(player, new ConcurrentHashMap<>()));
        else vanishedPlayers.remove(player.getUniqueId());
        player.getCurrentServer().ifPresent(connection -> {
            Session session = new Session(connection, revision.incrementAndGet(), vanished, false);
            sessions.put(player, session);
            sendState(session);
        });
    }

    /** Applies automatic vanish only for staff authorised to use the command. */
    public void applyVanish(Player player, RegisteredServer server) {
        if (canVanish(player)
                && player.getCurrentServer().filter(current -> current.getServer().equals(server)).isPresent()) {
            setVanished(player, true);
        }
    }

    /** Starts a fresh revision on every hop, including a return to the same backend. */
    public synchronized void beginSession(Player player, RegisteredServer server, Consumer<Boolean> completion) {
        ServerConnection connection = player.getCurrentServer()
                .filter(current -> current.getServer().equals(server)).orElse(null);
        if (connection == null) return;
        Session session = new Session(connection, revision.incrementAndGet(), isVanished(player), false);
        sessions.put(player, session);
        // Login bookkeeping runs independently. Keep the callback until ACK, transfer or disconnect.
        pendingSessions.put(player, new PendingSession(connection, completion));
        sendState(session);
    }

    public boolean isVisible(Player player) {
        Session session = sessions.get(player);
        ServerConnection connection = player.getCurrentServer().orElse(null);
        return !isVanished(player) && session != null && session.acknowledged
                && !session.vanished && session.connection == connection;
    }

    public List<Player> visiblePlayers() {
        return plugin.getServer().getAllPlayers().stream().filter(this::isVisible).toList();
    }

    public int visiblePlayerCount(RegisteredServer server) {
        return (int) server.getPlayersConnected().stream().filter(this::isVisible).count();
    }

    @Subscribe(order = PostOrder.EARLY)
    public synchronized void onPluginMessage(PluginMessageEvent event) {
        if (!CHANNEL.equals(event.getIdentifier())) return;
        event.setResult(PluginMessageEvent.ForwardResult.handled());
        if (!(event.getSource() instanceof ServerConnection source)
                || !(event.getTarget() instanceof Player player)
                || source.getPlayer() != player || !isCurrent(player, source)) {
            return;
        }
        VanishBridgeProtocol.Message message;
        try {
            message = VanishBridgeProtocol.decode(event.getData());
        } catch (IllegalArgumentException e) {
            plugin.getLogger().warn("Ignored malformed vanish message: {}", e.getMessage());
            return;
        }

        Session session = sessions.get(player);
        if (message.ready()) {
            // Post-connect first applies automatic vanish and starts the session.
            // Its initial send also handles READY arriving before that event.
            if (session != null && session.connection == source) sendState(session);
            return;
        }
        if (session == null || session.connection != source
                || session.revision != message.revision() || session.vanished != message.vanished()) {
            return;
        }
        Session acknowledged = new Session(source, session.revision, session.vanished, true);
        sessions.put(player, acknowledged);
        PendingSession pending = pendingSessions.get(player);
        if (pending != null && pending.connection == source && pendingSessions.remove(player, pending)) {
            plugin.getServer().getScheduler().buildTask(plugin, () -> {
                if (isCurrent(player, source)) pending.completion.accept(isVisible(player));
            }).schedule();
        }
    }

    private static boolean isCurrent(Player player, ServerConnection connection) {
        return player.getCurrentServer().orElse(null) == connection;
    }

    private void sendState(Session session) {
        session.connection.sendPluginMessage(CHANNEL,
                VanishBridgeProtocol.status(session.revision, session.vanished));
    }

    private synchronized void retryUnacknowledged() {
        for (Session session : sessions.values()) {
            if (!session.acknowledged && isCurrent(session.connection.getPlayer(), session.connection)) {
                sendState(session);
            }
        }
    }

    @Subscribe(order = PostOrder.LAST)
    public synchronized void onDisconnect(DisconnectEvent event) {
        Player player = event.getPlayer();
        if (isVanished(player)) vanishedPlayers.remove(player.getUniqueId());
        vanishedPlayers.values().forEach(vanish -> vanish.recipients.remove(player.getUniqueId(), player));
        sessions.remove(player);
        pendingSessions.remove(player);
    }

    @Subscribe(priority = Short.MIN_VALUE)
    public void onProxyPing(ProxyPingEvent event) {
        ServerPing ping = event.getPing();
        // Apply MiniMOTD's extra slot to the public count after other ping handlers run.
        int online = visiblePlayers().size();
        ServerPing.Builder builder = ping.asBuilder().onlinePlayers(online).maximumPlayers(online + 1);
        Collection<ServerPing.SamplePlayer> sample = ping.getPlayers()
                .map(ServerPing.Players::getSample).orElse(List.of());
        List<ServerPing.SamplePlayer> filteredSample = sample.stream()
                .filter(entry -> !vanishedPlayers.containsKey(entry.getId()))
                // Velocity's {players} hover lines have generated UUIDs.
                .filter(entry -> plugin.getServer().getPlayer(entry.getId())
                        .or(() -> plugin.getServer().getPlayer(entry.getName()))
                        .map(this::isVisible).orElse(true))
                .toList();
        event.setPing(builder.clearSamplePlayers().samplePlayers(filteredSample).build());
    }

    // A fresh vanish starts with no contacts. Backend switches retain the same proxy logins.
    private record Vanish(Player owner, ConcurrentHashMap<UUID, Player> recipients) {
    }

    private record Session(ServerConnection connection, long revision, boolean vanished, boolean acknowledged) {
    }

    private record PendingSession(ServerConnection connection, Consumer<Boolean> completion) {
    }
}
