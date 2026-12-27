package crabcraft.net.crabUtilities;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import com.google.gson.Gson;
import crabcraft.net.crabUtilities.afk.AfkManager;
import crabcraft.net.crabUtilities.metrics.BackendSnapshot;
import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.scheduler.BukkitTask;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;

import java.time.Instant;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;

final class PaperMetrics implements Listener, AutoCloseable {
    private static final Gson GSON = new Gson();
    private final double[] ticks = new double[1200];
    private int cursor, count;
    private long over50, over100, over500;
    private final LongAdder chat = new LongAdder();
    private final AtomicBoolean publishing = new AtomicBoolean();
    private final JedisPool pool;
    private final BukkitTask task;
    private boolean failed;

    PaperMetrics(CrabUtilities plugin, AfkManager afk, String server) {
        var config = plugin.getConfig();
        String password = config.getString("redis.password", "");
        pool = new JedisPool(new JedisPoolConfig(), config.getString("redis.host", "localhost"),
                config.getInt("redis.port", 6379), 2000, password.isEmpty() ? null : password);
        String key = BackendSnapshot.key(server);
        Bukkit.getPluginManager().registerEvents(this, plugin);
        task = Bukkit.getScheduler().runTaskTimer(plugin, () -> sample(plugin, afk, key), 100L, 100L);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        chat.increment();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onTick(ServerTickEndEvent event) {
        double ms = event.getTickDuration();
        ticks[cursor] = ms;
        cursor = (cursor + 1) % ticks.length;
        if (count < ticks.length) count++;
        if (ms > 50) over50++;
        if (ms > 100) over100++;
        if (ms > 500) over500++;
    }

    private void sample(CrabUtilities plugin, AfkManager afk, String key) {
        if (count == 0 || publishing.get()) return;
        var players = Bukkit.getOnlinePlayers();
        int online = players.size();
        int idle = (int) players.stream().filter(p -> afk.isAfk(p.getUniqueId())).count();
        var worlds = Bukkit.getWorlds().stream().map(w -> new BackendSnapshot.World(w.getName(),
                w.getPlayerCount(), w.getChunkCount(), w.getEntityCount(),
                w.getViewDistance(), w.getSimulationDistance())).toList();
        long timestamp = Instant.now().getEpochSecond();
        double tps = Bukkit.getTPS()[0];
        double[] window = Arrays.copyOf(ticks, count);
        long slow = over50, slower = over100, stalled = over500, messages = chat.sum();

        // Only immutable values and the private tick copy cross the thread boundary.
        publishing.set(true);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                Arrays.sort(window);
                var snapshot = new BackendSnapshot(timestamp, online, idle, messages, tps,
                        Arrays.stream(window).average().orElseThrow(),
                        window[(window.length * 95 - 1) / 100], window[(window.length * 99 - 1) / 100],
                        slow, slower, stalled, worlds, BackendSnapshot.Jvm.sample());
                try (var redis = pool.getResource()) {
                    redis.setex(key, BackendSnapshot.TTL_SECONDS, GSON.toJson(snapshot));
                }
                failed = false;
            } catch (RuntimeException e) {
                if (!failed && !pool.isClosed()) plugin.getLogger().warning("Metrics publish failed: " + e.getMessage());
                failed = true;
            } finally {
                publishing.set(false);
            }
        });
    }

    @Override
    public void close() {
        task.cancel();
        HandlerList.unregisterAll(this);
        pool.close();
    }
}
