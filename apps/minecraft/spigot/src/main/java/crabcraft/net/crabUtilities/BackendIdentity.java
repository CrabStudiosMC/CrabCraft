package crabcraft.net.crabUtilities;

import com.destroystokyo.paper.event.server.PaperServerListPingEvent;
import crabcraft.net.crabUtilities.identity.BackendProbe;
import crabcraft.net.crabUtilities.redis.RedisPools;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.scheduler.BukkitTask;
import redis.clients.jedis.JedisPool;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.logging.Logger;

/** The proxy owns registration names. Never infer one from a local IP or a player route. */
final class BackendIdentity implements Listener, AutoCloseable {
    private final Logger logger;
    private final ArrayBlockingQueue<String> tickets = new ArrayBlockingQueue<>(16);
    private final AtomicBoolean checking = new AtomicBoolean();
    private final Claims claims = new Claims();
    private volatile String name;
    private final JedisPool pool;
    private final BukkitTask task;
    private boolean failed;
    private boolean ambiguous;
    private boolean startupComplete;
    private final long started = System.nanoTime();

    BackendIdentity(CrabUtilities plugin) {
        logger = plugin.getLogger();
        name = override(plugin.getConfig().getString("backend-name", ""));
        if (!name.isEmpty()) {
            pool = null;
            task = null;
            return;
        }
        pool = RedisPools.open(plugin.getConfig(), 1);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        task = plugin.getServer().getScheduler().runTaskTimerAsynchronously(plugin, this::refresh, 20, 20);
    }

    static Supplier<String> forFeature(String configured, Supplier<String> shared) {
        String override = override(configured);
        return override.isEmpty() ? shared : () -> override;
    }

    private static String override(String value) {
        return value == null || value.trim().equalsIgnoreCase("auto") ? "" : value.trim();
    }

    String name() {
        return name;
    }

    @EventHandler
    public void onPing(PaperServerListPingEvent event) {
        var address = event.getClient().getVirtualHost();
        if (address == null) return;
        String ticket = BackendProbe.ticket(address.getHostString());
        if (ticket != null) tickets.offer(ticket);
    }

    private void refresh() {
        if (!checking.compareAndSet(false, true)) return;
        try {
            long now = System.nanoTime();
            if (!tickets.isEmpty()) {
                var batch = new ArrayList<String>();
                tickets.drainTo(batch);
                try (var redis = pool.getResource()) {
                    for (String ticket : batch) {
                        String registered = redis.getDel(ticket);
                        if (registered != null && !registered.isBlank()) claims.record(registered, now);
                    }
                    failed = false;
                } catch (RuntimeException e) {
                    if (!failed && !pool.isClosed()) logger.warning("Backend discovery failed: " + e.getMessage());
                    failed = true;
                }
            }
            if (pool.isClosed()) return;
            String next = claims.resolve(now);
            if (claims.ambiguous() && !ambiguous) {
                logger.warning("Multiple Velocity names point here. Set backend-name in config.yml to select one.");
            }
            ambiguous = claims.ambiguous();
            if (!next.equals(name)) {
                name = next;
                if (!next.isEmpty()) logger.info("Detected Velocity backend '" + next + "'");
                else if (!ambiguous) logger.warning("Lost Velocity backend identity, waiting for discovery.");
            }
            if (!name.isEmpty()) startupComplete = true;
            if (!startupComplete && !ambiguous && now - started >= Claims.EXPIRY) {
                logger.warning("Waiting for Velocity discovery. Check Redis and enable-status, or set backend-name in config.yml.");
                startupComplete = true;
            }
        } finally {
            checking.set(false);
        }
    }

    @Override
    public void close() {
        if (task == null) return;
        task.cancel();
        HandlerList.unregisterAll(this);
        pool.close();
    }

    static final class Claims {
        static final long EXPIRY = TimeUnit.SECONDS.toNanos(BackendProbe.INTERVAL_SECONDS * 4L);
        private final Map<String, Long> seen = new HashMap<>();

        void record(String name, long now) {
            seen.put(name, now);
        }

        boolean ambiguous() {
            return seen.size() > 1;
        }

        String resolve(long now) {
            seen.values().removeIf(last -> now - last >= EXPIRY);
            return seen.size() == 1 ? seen.keySet().iterator().next() : "";
        }
    }
}
