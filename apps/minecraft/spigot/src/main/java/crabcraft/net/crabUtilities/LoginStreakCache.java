package crabcraft.net.crabUtilities;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import crabcraft.net.crabUtilities.redis.RedisPools;
import crabcraft.net.crabUtilities.redis.RedisSubscription;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Keep local players' streaks ready for PlaceholderAPI without synchronous Redis calls. */
public class LoginStreakCache implements Listener {

    public static final String HASH_KEY = "crabutilities:streaks";
    public static final String UPDATE_CHANNEL = "crabutilities:streaks-updates";

    private final Plugin plugin;

    private static final StreakSnapshot LOADING = new StreakSnapshot(0, 0, 0, 0, 0, 0, false);
    private final ConcurrentHashMap<UUID, StreakSnapshot> cache = new ConcurrentHashMap<>();

    private volatile JedisPool jedisPool;
    private RedisSubscription subscription;

    public LoginStreakCache(Plugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        jedisPool = RedisPools.open(plugin.getConfig(), 2);
        subscription = new RedisSubscription(jedisPool, plugin.getLogger(),
                this::ingest, connected -> {
                    if (connected) plugin.getServer().getScheduler().runTask(plugin, this::primeOnlinePlayers);
                }, UPDATE_CHANNEL);
        plugin.getLogger().info("Login streak cache started; Redis will be retried asynchronously if unavailable.");
    }

    public void shutdown() {
        if (subscription != null) subscription.close();
        if (jedisPool != null && !jedisPool.isClosed()) {
            try { jedisPool.close(); } catch (NoClassDefFoundError ignored) {}
            jedisPool = null;
        }
        cache.clear();
    }

    public StreakSnapshot get(UUID uuid) {
        var current = cache.get(uuid);
        return current == LOADING ? null : current;
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        load(List.of(event.getPlayer().getUniqueId()));
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        // Drop offline players to keep the cache tight; the next login
        // re-warms it before placeholders fire.
        cache.remove(event.getPlayer().getUniqueId());
    }

    private void primeOnlinePlayers() {
        if (jedisPool != null) load(plugin.getServer().getOnlinePlayers().stream().map(Player::getUniqueId).toList());
    }

    private void load(List<UUID> players) {
        if (players.isEmpty()) return;
        for (UUID id : players) cache.putIfAbsent(id, LOADING);
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            JedisPool pool = jedisPool;
            if (pool == null || pool.isClosed()) return;
            String[] fields = players.stream().map(UUID::toString).toArray(String[]::new);
            try (Jedis jedis = pool.getResource()) {
                for (String json : jedis.hmget(HASH_KEY, fields)) {
                    if (json != null) ingest(json);
                }
            } catch (RuntimeException e) {
                plugin.getLogger().fine("Could not load login streaks: " + e.getMessage());
            }
        });
    }

    private void ingest(String json) {
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            UUID uuid = UUID.fromString(obj.get("uuid").getAsString());
            if (!cache.containsKey(uuid)) return;
            int current = obj.has("current_streak") ? obj.get("current_streak").getAsInt() : 0;
            int pending = obj.has("pending_streak") ? obj.get("pending_streak").getAsInt() : current;
            int longest = obj.has("longest_streak") ? obj.get("longest_streak").getAsInt() : 0;
            long lastLogin = obj.has("last_login_at") ? obj.get("last_login_at").getAsLong() : 0L;
            long startedAt = obj.has("streak_started_at") ? obj.get("streak_started_at").getAsLong() : lastLogin;
            long expiresAt = obj.has("expires_at") ? obj.get("expires_at").getAsLong() : 0L;
            boolean active = obj.has("active") ? obj.get("active").getAsBoolean() : current > 0;
            StreakSnapshot incoming =
                    new StreakSnapshot(current, pending, longest, lastLogin, startedAt, expiresAt, active);
            cache.computeIfPresent(uuid, (id, previous) -> preferNewerSnapshot(previous, incoming));
        } catch (Exception e) {
            plugin.getLogger().fine("Bad streak update payload: " + e.getMessage());
        }
    }

    static StreakSnapshot preferNewerSnapshot(StreakSnapshot cached, StreakSnapshot incoming) {
        return incoming.lastLoginAt >= cached.lastLoginAt ? incoming : cached;
    }

    public Map<UUID, StreakSnapshot> snapshot() {
        var loaded = new java.util.HashMap<>(cache);
        loaded.values().removeIf(value -> value == LOADING);
        return Map.copyOf(loaded);
    }

    public static final class StreakSnapshot {
        public final int currentStreak;
        public final int pendingStreak;
        public final int longestStreak;
        public final long lastLoginAt;
        public final long streakStartedAt;
        public final long expiresAt;
        public final boolean active;

        public StreakSnapshot(int currentStreak, int pendingStreak, int longestStreak,
                              long lastLoginAt, long streakStartedAt,
                              long expiresAt, boolean active) {
            this.currentStreak = currentStreak;
            this.pendingStreak = pendingStreak;
            this.longestStreak = longestStreak;
            this.lastLoginAt = lastLoginAt;
            this.streakStartedAt = streakStartedAt;
            this.expiresAt = expiresAt;
            this.active = active;
        }

        /**
         * Whether the streak is still alive at {@code nowEpochSeconds}.
         *
         * <p>The {@code active} / {@code currentStreak} fields are baked
         * into the Redis payload when Velocity last recorded a qualified
         * day, so they go stale while the player is away — a hash entry
         * from a week ago still says {@code active: true}. Consumers must
         * re-check against {@code expiresAt} at read time via this method
         * instead of trusting the stored flag.
         */
        public boolean isActiveAt(long nowEpochSeconds) {
            return pendingStreak > 0 && nowEpochSeconds < expiresAt;
        }

        /** Live streak at {@code nowEpochSeconds}; {@code 0} once lapsed. */
        public int currentStreakAt(long nowEpochSeconds) {
            return isActiveAt(nowEpochSeconds) ? pendingStreak : 0;
        }
    }
}
