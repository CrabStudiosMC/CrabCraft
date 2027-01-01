package crabcraft.net.crabUtilities.spectator;

import crabcraft.net.crabUtilities.CrabMessages;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Returns spectators to the location where they entered spectator mode. */
public final class SpectatorBackCommand implements CommandExecutor, Listener {

    private final Map<UUID, Location> startingLocations = new ConcurrentHashMap<>();

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGameModeChange(PlayerGameModeChangeEvent event) {
        if (event.getNewGameMode() == GameMode.SPECTATOR) {
            startingLocations.put(event.getPlayer().getUniqueId(), event.getPlayer().getLocation().clone());
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        startingLocations.remove(event.getPlayer().getUniqueId());
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(CrabMessages.error("Only players can use /specback."));
            return true;
        }
        if (args.length != 0) {
            player.sendMessage(CrabMessages.error("Usage: /specback"));
            return true;
        }
        if (player.getGameMode() != GameMode.SPECTATOR) {
            player.sendMessage(CrabMessages.error("Switch to spectator mode first."));
            return true;
        }

        Location startingLocation = startingLocations.get(player.getUniqueId());
        if (startingLocation == null) {
            player.sendMessage(CrabMessages.error("No spectator start point saved."));
            return true;
        }

        player.teleportAsync(startingLocation).whenComplete((success, error) -> {
            if (!player.isOnline()) {
                return;
            }
            if (error != null || !Boolean.TRUE.equals(success)) {
                player.sendMessage(CrabMessages.error(
                        "Couldn't return to your spectator start point."));
                return;
            }
            player.sendMessage(CrabMessages.success("Returned to your spectator start point."));
        });
        return true;
    }
}
