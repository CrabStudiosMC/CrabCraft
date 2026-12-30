package crabcraft.net.crabUtilities.settings;

import crabcraft.net.crabUtilities.CrabMessages;
import crabcraft.net.crabUtilities.CrabUtilities;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

/** Check only opted-in players, with one shared task while anyone is watching. */
public final class CoordinateHudManager implements Listener {
    private static final Component[] DIRECTIONS = Stream.of("S", "SW", "W", "NW", "N", "NE", "E", "SE")
            .map(direction -> Component.text(" (" + direction + ")", CrabMessages.MUTED))
            .toArray(Component[]::new);
    private final CrabUtilities plugin;
    private final Map<Player, Display> viewers = new HashMap<>();
    private BukkitTask task;

    public CoordinateHudManager(CrabUtilities plugin, PlayerSettingsService service) {
        this.plugin = plugin;
        service.addListener(this::onSettingsChanged);
    }

    private void onSettingsChanged(UUID id, PlayerSettings settings) {
        Player player = Bukkit.getPlayer(id);
        if (player == null) return;
        if (!settings.coordinateHud()) {
            remove(player);
            return;
        }
        viewers.computeIfAbsent(player, ignored -> new Display());
        if (task == null) task = Bukkit.getScheduler().runTaskTimer(plugin, this::refresh, 0L, 2L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        remove(event.getPlayer());
    }

    private void remove(Player player) {
        if (viewers.remove(player) != null && viewers.isEmpty()) shutdown();
    }

    public void shutdown() {
        if (task != null) task.cancel();
        task = null;
        viewers.clear();
    }

    private void refresh() {
        viewers.forEach((player, display) -> {
            if (plugin.isVanished(player)) return;
            Component message = display.update(Location.locToBlock(player.getX()), Location.locToBlock(player.getY()),
                    Location.locToBlock(player.getZ()), player.getYaw());
            if (message != null) player.sendActionBar(message);
        });
    }

    static final class Display {
        private int x, y, z, direction, idle;
        private float lastYaw;
        private Component message;

        /** Update immediately on movement and refresh the same component once a second while still. */
        Component update(int x, int y, int z, float yaw) {
            int facing = yaw == lastYaw ? direction : Math.round(((yaw % 360f + 360f) % 360f) / 45f) % 8;
            lastYaw = yaw;
            if (message == null || this.x != x || this.y != y || this.z != z || direction != facing) {
                this.x = x;
                this.y = y;
                this.z = z;
                direction = facing;
                message = Component.text(x + " " + y + " " + z, CrabMessages.TEXT)
                        .append(DIRECTIONS[facing]);
            } else if (++idle < 10) {
                return null;
            }
            idle = 0;
            return message;
        }
    }
}
