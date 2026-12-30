package crabcraft.net.crabUtilities.chat.bridge;

import crabcraft.net.crabUtilities.PaperVanishManager;
import crabcraft.net.crabUtilities.chatbridge.ChatBridgeProtocol;
import crabcraft.net.crabUtilities.config.MessageTemplates;
import crabcraft.net.crabUtilities.moderation.ModerationMessages;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Lets Paper own local chat processing while Velocity remains authoritative
 * for cross-server routing and state.
 */
public final class PaperChatBridge implements Listener, PluginMessageListener {

    private static final String STAFF_PERMISSION = "crabutilities.staffchat";
    private static final GsonComponentSerializer GSON = GsonComponentSerializer.gson();

    private final Plugin plugin;
    private final Supplier<MessageTemplates> messages;
    private final PaperVanishManager vanish;
    private final Map<UUID, ChatBridgeProtocol.Packet> muteStates = new ConcurrentHashMap<>();

    public PaperChatBridge(Plugin plugin, Supplier<MessageTemplates> messages, PaperVanishManager vanish) {
        this.messages = messages;
        this.plugin = plugin;
        this.vanish = vanish;
    }

    public void start() {
        plugin.getServer().getMessenger().registerOutgoingPluginChannel(
                plugin, ChatBridgeProtocol.CHANNEL);
        plugin.getServer().getMessenger().registerIncomingPluginChannel(
                plugin, ChatBridgeProtocol.CHANNEL, this);
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    public void shutdown() {
        HandlerList.unregisterAll(this);
        plugin.getServer().getMessenger().unregisterIncomingPluginChannel(
                plugin, ChatBridgeProtocol.CHANNEL, this);
        plugin.getServer().getMessenger().unregisterOutgoingPluginChannel(
                plugin, ChatBridgeProtocol.CHANNEL);
        muteStates.clear();
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        if (denyChat(event.getPlayer(), null, false)) event.setCancelled(true);
    }

    public boolean canSpeak(UUID playerId) {
        return allowsSpeech(muteStates.get(playerId));
    }

    private static boolean allowsSpeech(ChatBridgeProtocol.Packet state) {
        // A new connection must receive its first proxy snapshot before transmitting.
        return state != null && (!state.enabled()
                || state.expiresAt() != null && state.expiresAt() <= Instant.now().getEpochSecond());
    }

    private boolean denyChat(Player player, String command, boolean allowedInVanish) {
        var state = muteStates.get(player.getUniqueId());
        boolean muted = !allowsSpeech(state);
        if (!muted && (allowedInVanish || !vanish.isVanished(player))) return false;
        if (command != null && !isChatCommand(command)) return false;

        if (state == null) {
            // Never treat a missing join packet as permission to chat. Request a fresh
            // snapshot through this player's own backend connection.
            sendToProxy(player, ChatBridgeProtocol.muteRequest());
            player.sendMessage(messages.get().render("punishments.chat-connecting"));
        } else if (muted) {
            player.sendMessage(ModerationMessages.muted(messages.get(), state.content(), state.expiresAt()));
        } else {
            player.sendMessage(messages.get().render(
                    vanish.isPending(player) ? "punishments.chat-connecting" : "vanish.chat-blocked"));
        }
        return true;
    }

    private static boolean isChatCommand(String input) {
        int end = 1;
        while (end < input.length() && !Character.isWhitespace(input.charAt(end))) end++;
        String label = input.substring(1, end).toLowerCase(Locale.ROOT);
        if (ChatCommandParser.isChatLabel(label)) return true;
        // Resolve installed plugin aliases (e.g. Essentials' /pm) without
        // capturing short aliases belonging to unrelated commands.
        var command = Bukkit.getPluginCommand(label);
        return command != null && ChatCommandParser.isChatLabel(command.getName());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        ChatCommandParser.Parsed command = ChatCommandParser.parse(event.getMessage());
        boolean allowedInVanish = switch (command.type()) {
            case PRIVATE, REPLY -> !vanish.isPending(event.getPlayer());
            case STAFF -> true;
            case NONE -> false;
        };
        if (denyChat(event.getPlayer(), event.getMessage(), allowedInVanish)) {
            event.setCancelled(true);
            return;
        }
        if (!command.recognised()) return;

        event.setCancelled(true);
        Player player = event.getPlayer();
        if (!command.valid()) {
            sendUsage(player, command.type());
            return;
        }

        try {
            switch (command.type()) {
                case PRIVATE -> sendToProxy(player,
                        ChatBridgeProtocol.privateRequest(command.target(), command.message()));
                case REPLY -> sendToProxy(player,
                        ChatBridgeProtocol.replyRequest(command.message()));
                case STAFF -> {
                    if (!player.hasPermission(STAFF_PERMISSION)) {
                        player.sendMessage(Component.text(
                                "You do not have permission to use staff chat.", NamedTextColor.RED));
                        return;
                    }
                    sendToProxy(player, ChatBridgeProtocol.staffRequest(
                            GSON.serialize(Component.text(command.message()))));
                }
                case NONE -> {
                    // Handled by the early return above.
                }
            }
        } catch (IllegalArgumentException e) {
            player.sendMessage(Component.text("That chat message is too large.", NamedTextColor.RED));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        muteStates.remove(event.getPlayer().getUniqueId());
    }

    @Override
    public void onPluginMessageReceived(String channel, Player carrier, byte[] message) {
        if (!ChatBridgeProtocol.CHANNEL.equals(channel)) return;

        ChatBridgeProtocol.Packet packet;
        try {
            packet = ChatBridgeProtocol.decode(message);
        } catch (IllegalArgumentException e) {
            plugin.getLogger().warning("Ignored malformed chat bridge payload: " + e.getMessage());
            return;
        }

        UUID playerId = packet.playerId();
        if (playerId == null || !playerId.equals(carrier.getUniqueId())) {
            plugin.getLogger().warning("Ignored chat bridge payload delivered through the wrong player");
            return;
        }

        switch (packet.type()) {
            case DELIVERY -> deliver(carrier, packet.content());
            case MUTE_STATE -> muteStates.put(playerId, packet);
            default -> plugin.getLogger().warning(
                    "Ignored server-bound chat bridge packet of type " + packet.type());
        }
    }

    private void deliver(Player player, String componentJson) {
        Component component;
        try {
            component = GSON.deserialize(componentJson);
        } catch (Exception e) {
            plugin.getLogger().warning("Ignored invalid chat component from Velocity");
            return;
        }

        runOnMain(() -> {
            if (player.isOnline()) player.sendMessage(component);
        });
    }

    private void sendToProxy(Player player, byte[] payload) {
        runOnMain(() -> {
            if (!player.isOnline()) return;
            try {
                player.sendPluginMessage(plugin, ChatBridgeProtocol.CHANNEL, payload);
            } catch (IllegalArgumentException | IllegalStateException e) {
                plugin.getLogger().warning("Chat bridge send failed: " + e.getMessage());
                player.sendMessage(Component.text(
                        "Network chat is temporarily unavailable.", NamedTextColor.RED));
            }
        });
    }

    private void runOnMain(Runnable task) {
        if (Bukkit.isPrimaryThread()) {
            task.run();
        } else {
            Bukkit.getScheduler().runTask(plugin, task);
        }
    }

    private static void sendUsage(Player player, ChatCommandParser.Type type) {
        String usage = switch (type) {
            case PRIVATE -> "Usage: /msg <player> <message>";
            case REPLY -> "Usage: /r <message>";
            case STAFF -> "Usage: /sc <message>";
            case NONE -> "";
        };
        if (!usage.isEmpty()) {
            player.sendMessage(Component.text(usage, NamedTextColor.RED));
        }
    }
}
