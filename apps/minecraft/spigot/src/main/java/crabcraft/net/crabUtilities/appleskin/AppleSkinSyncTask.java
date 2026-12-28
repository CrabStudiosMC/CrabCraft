package crabcraft.net.crabUtilities.appleskin;

import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;

/** One server tick task, active only while AppleSkin clients are listening. */
final class AppleSkinSyncTask implements Runnable {
    private final Plugin plugin;
    private final long generation = AppleSkinIntegration.currentGeneration();
    private final Map<Player, LastSent> players = new HashMap<>();
    private BukkitTask task;

    AppleSkinSyncTask(Plugin plugin) {
        this.plugin = plugin;
    }

    void add(Player player) {
        players.computeIfAbsent(player, ignored -> new LastSent());
        if (task == null) task = plugin.getServer().getScheduler().runTaskTimer(plugin, this, 1, 1);
    }

    void remove(Player player) {
        if (players.remove(player) != null && players.isEmpty()) cancel();
    }

    void cancel() {
        if (task != null) task.cancel();
        task = null;
        players.clear();
    }

    @Override
    public void run() {
        if (!AppleSkinIntegration.isCurrentGeneration(generation)) {
            cancel();
            return;
        }
        players.forEach((player, last) -> {
            float saturation = player.getSaturation();
            if (last.saturationChanged(saturation)) send(player, AppleSkinIntegration.SATURATION_CHANNEL, saturation);
            float exhaustion = player.getExhaustion();
            if (last.exhaustionChanged(exhaustion)) send(player, AppleSkinIntegration.EXHAUSTION_CHANNEL, exhaustion);
        });
    }

    private void send(Player player, String channel, float value) {
        player.sendPluginMessage(plugin, channel, ByteBuffer.allocate(Float.BYTES).putFloat(value).array());
    }

    static final class LastSent {
        private float saturation = -1;
        private float exhaustion = -1;

        boolean saturationChanged(float value) {
            if (saturation == value) return false;
            saturation = value;
            return true;
        }

        boolean exhaustionChanged(float value) {
            if (Math.abs(exhaustion - value) < 0.01F) return false;
            exhaustion = value;
            return true;
        }
    }
}
