package crabcraft.net.crabUtilities.coordinates;

import crabcraft.net.crabUtilities.CrabMessages;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;

public final class DeathCoordinatesListener implements Listener {

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        Location location = player.getLocation();
        String coordinates = location.getBlockX() + ", " + location.getBlockY() + ", " + location.getBlockZ();
        player.sendMessage(CrabMessages.accent("You died at ")
                .append(CrabMessages.highlight(coordinates))
                .append(CrabMessages.accent(".")));
    }
}
