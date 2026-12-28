package crabcraft.net.crabUtilities.afk;

import crabcraft.net.crabUtilities.CrabMessages;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.util.UUID;

/** Cosmetic AFK status; never changes damage, movement, sleep or other gameplay. */
public final class AfkManager implements Listener, CommandExecutor {

    private final Plugin plugin;
    private final AfkTracker tracker = new AfkTracker(Duration.ofMinutes(5).toNanos());
    private BukkitTask idleTask;

    public AfkManager(Plugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        if (idleTask != null) return;
        long now = System.nanoTime();
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            tracker.add(player.getUniqueId(), now);
        }
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        idleTask = plugin.getServer().getScheduler().runTaskTimer(plugin, this::checkIdle, 20L, 20L);
    }

    public void shutdown() {
        if (idleTask != null) {
            idleTask.cancel();
            idleTask = null;
        }
        HandlerList.unregisterAll(this);
        tracker.clear();
    }

    public boolean isAfk(UUID uuid) {
        return uuid != null && tracker.isAfk(uuid);
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(CrabMessages.error("Only players can use /afk."));
            return true;
        }
        if (!sender.hasPermission("crabutilities.afk")) {
            sender.sendMessage(CrabMessages.error("You do not have permission to use /afk."));
            return true;
        }
        if (args.length != 0) {
            sender.sendMessage(CrabMessages.error("Usage: /afk"));
            return true;
        }
        sendStatus(player, tracker.toggle(player.getUniqueId(), System.nanoTime()));
        return true;
    }

    private void checkIdle() {
        long now = System.nanoTime();
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            if (tracker.markIdle(player.getUniqueId(), now)) sendStatus(player, true);
        }
    }

    private static void sendStatus(Player player, boolean afk) {
        player.sendMessage(CrabMessages.muted(afk ? "You are now AFK." : "You are no longer AFK."));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        tracker.add(event.getPlayer().getUniqueId(), System.nanoTime());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        tracker.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (!event.hasChangedPosition() && !event.hasChangedOrientation()) return;
        Player player = event.getPlayer();
        if (tracker.recordActivity(player.getUniqueId(), System.nanoTime())) sendStatus(player, false);
    }
}
