package crabcraft.net.crabUtilities.appleskin;

import io.papermc.paper.event.world.WorldGameRuleChangeEvent;
import org.bukkit.GameRules;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerRegisterChannelEvent;
import org.bukkit.event.player.PlayerUnregisterChannelEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.Messenger;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.Nullable;

import java.util.List;

public final class AppleSkinIntegration implements Listener {

    static final String SATURATION_CHANNEL = "appleskin:saturation";
    static final String EXHAUSTION_CHANNEL = "appleskin:exhaustion";
    private static final String NATURAL_REGENERATION_CHANNEL =
            "appleskin:natural_regeneration";
    private static final List<String> CHANNELS = List.of(
            SATURATION_CHANNEL,
            EXHAUSTION_CHANNEL,
            NATURAL_REGENERATION_CHANNEL);

    private static @Nullable AppleSkinIntegration listener;
    private static volatile boolean enabled;
    private static volatile long generation;

    private final JavaPlugin plugin;
    private final AppleSkinSyncTask sync;

    private AppleSkinIntegration(JavaPlugin plugin) {
        this.plugin = plugin;
        this.sync = new AppleSkinSyncTask(plugin);
    }

    public static synchronized boolean enable(@NotNull JavaPlugin plugin) {
        if (!plugin.getConfig().getBoolean("mod-protocols.appleskin.enabled", true)) {
            disable(plugin);
            plugin.getLogger().info("AppleSkin integration disabled in config.");
            return false;
        }
        if (enabled) {
            return true;
        }

        generation++;

        try {
            listener = new AppleSkinIntegration(plugin);
            plugin.getServer().getPluginManager().registerEvents(listener, plugin);

            final Messenger messenger = plugin.getServer().getMessenger();
            CHANNELS.forEach(channel ->
                    messenger.registerOutgoingPluginChannel(plugin, channel));

            enabled = true;
            for (Player player : plugin.getServer().getOnlinePlayers()) {
                var channels = player.getListeningPluginChannels();
                if (channels.contains(SATURATION_CHANNEL)) listener.sync.add(player);
                if (channels.contains(NATURAL_REGENERATION_CHANNEL)) listener.syncNaturalRegeneration(player);
            }
            plugin.getLogger().info("AppleSkin integration enabled");
            return true;
        } catch (LinkageError | RuntimeException exception) {
            disable(plugin);
            plugin.getLogger().warning(
                    "AppleSkin integration could not initialise: " + exception.getMessage());
            return false;
        }
    }

    public static synchronized void disable(@NotNull JavaPlugin plugin) {
        invalidateTasks();

        if (listener != null) {
            listener.sync.cancel();
            HandlerList.unregisterAll(listener);
            listener = null;
        }
        final Messenger messenger = plugin.getServer().getMessenger();
        CHANNELS.forEach(channel ->
                messenger.unregisterOutgoingPluginChannel(plugin, channel));
    }

    public static boolean isEnabled() {
        return enabled;
    }

    static long currentGeneration() {
        return generation;
    }

    static boolean isCurrentGeneration(long expected) {
        return enabled && generation == expected;
    }

    static void invalidateTasks() {
        enabled = false;
        generation++;
    }

    @EventHandler
    private void onPlayerRegisterChannel(final PlayerRegisterChannelEvent event) {
        if (event.getChannel().equals(SATURATION_CHANNEL)) {
            sync.add(event.getPlayer());
        } else if (event.getChannel().equals(NATURAL_REGENERATION_CHANNEL)) {
            syncNaturalRegeneration(event.getPlayer());
        }
    }

    @EventHandler
    private void onPlayerUnregisterChannel(PlayerUnregisterChannelEvent event) {
        if (event.getChannel().equals(SATURATION_CHANNEL)) sync.remove(event.getPlayer());
    }

    @EventHandler
    private void onQuit(PlayerQuitEvent event) {
        sync.remove(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    private void onPlayerChangedWorld(final PlayerChangedWorldEvent event) {
        if (event.getPlayer().getListeningPluginChannels()
                .contains(NATURAL_REGENERATION_CHANNEL)) {
            syncNaturalRegeneration(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    private void onGameRuleChange(final WorldGameRuleChangeEvent event) {
        if (event.getGameRule() != GameRules.NATURAL_HEALTH_REGENERATION) return;
        boolean enabled = Boolean.parseBoolean(event.getValue());
        for (Player player : event.getWorld().getPlayers()) {
            if (player.getListeningPluginChannels().contains(NATURAL_REGENERATION_CHANNEL)) {
                sendNaturalRegeneration(player, enabled);
            }
        }
    }

    private void syncNaturalRegeneration(Player player) {
        sendNaturalRegeneration(player,
                Boolean.TRUE.equals(player.getWorld().getGameRuleValue(GameRules.NATURAL_HEALTH_REGENERATION)));
    }

    private void sendNaturalRegeneration(Player player, boolean enabled) {
        player.sendPluginMessage(plugin, NATURAL_REGENERATION_CHANNEL, new byte[] {(byte) (enabled ? 1 : 0)});
    }
}
