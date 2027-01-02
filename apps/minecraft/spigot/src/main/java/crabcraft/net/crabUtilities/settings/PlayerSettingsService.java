package crabcraft.net.crabUtilities.settings;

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

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Redis-backed session cache. Only the server thread publishes changes to Bukkit listeners. */
public class PlayerSettingsService implements Listener {

    public static final String HASH_KEY = "crabutilities:settings";
    public static final String SET_CHANNEL = "crabutilities:settings-set";
    public static final String UPDATE_CHANNEL = "crabutilities:settings-updates";

    // A cache miss can race the proxy's login broadcast. Keep the prefix hidden until
    // we receive actual settings, including an empty object for a new player.
    private static final PlayerSettings UNAVAILABLE = PlayerSettings.DEFAULTS.withShowPrefix(false);

    private final Plugin plugin;

    private static final class Session {
        final String origin = UUID.randomUUID().toString();
        volatile PlayerSettings settings;
    }

    private record Pending(UUID id, Session session, PlayerSettings previous) {}

    private final ConcurrentHashMap<UUID, Session> sessions = new ConcurrentHashMap<>();
    private final List<SettingsListener> listeners = new ArrayList<>();

    private volatile JedisPool jedisPool;
    private RedisSubscription subscription;
    private volatile boolean redisFailureLogged;

    public PlayerSettingsService(Plugin plugin) {
        this.plugin = plugin;
    }

    @FunctionalInterface
    public interface SettingsListener {
        void onSettingsChanged(UUID uuid, PlayerSettings settings);
    }

    public void addListener(SettingsListener listener) {
        listeners.add(listener);
    }

    public void start() {
        jedisPool = RedisPools.open(plugin.getConfig(), 4);
        subscription = new RedisSubscription(jedisPool, plugin.getLogger(),
                this::ingest, connected -> plugin.getServer().getScheduler().runTask(plugin,
                        () -> primeOnlinePlayers(connected)), UPDATE_CHANNEL);
        plugin.getLogger().info("Player settings service started; Redis will be retried asynchronously if unavailable.");
    }

    public void shutdown() {
        if (subscription != null) subscription.close();
        if (jedisPool != null && !jedisPool.isClosed()) {
            try { jedisPool.close(); } catch (NoClassDefFoundError ignored) {}
            jedisPool = null;
        }
        listeners.clear();
        sessions.clear();
    }

    /** Applies a settings broadcast ({@code {uuid, ...fields}}) to the cache. */
    private void ingest(String message) {
        try {
            JsonObject obj = JsonParser.parseString(message).getAsJsonObject();
            UUID uuid = UUID.fromString(obj.get("uuid").getAsString());
            Session session = sessions.get(uuid);
            if (session == null) return; // The broadcast also covers players on other backends.
            // This session applied its own click immediately. Its echo may predate the next click.
            if (obj.has("origin") && session.origin.equals(obj.get("origin").getAsString())) return;
            PlayerSettings settings = PlayerSettings.fromJson(obj);
            plugin.getServer().getScheduler().runTask(plugin, () -> apply(uuid, session, settings));
        } catch (Exception e) {
            plugin.getLogger().fine("Bad settings update payload: " + e.getMessage());
        }
    }

    /** Returns the cached settings for a player, or {@link PlayerSettings#DEFAULTS} if not loaded. */
    public PlayerSettings get(UUID uuid) {
        Session session = sessions.get(uuid);
        return session == null || session.settings == null ? PlayerSettings.DEFAULTS : session.settings;
    }

    public PhantomMode getPhantomMode(UUID uuid) {
        return get(uuid).phantomMode();
    }

    public boolean isMentionPingsEnabled(UUID uuid) {
        return get(uuid).mentionPings();
    }

    public boolean isAcceptingMessages(UUID uuid) {
        return get(uuid).acceptMessages();
    }

    public boolean isLocatorBarEnabled(UUID uuid) {
        return get(uuid).locatorBar();
    }

    public boolean isBingoMessagesEnabled(UUID uuid) {
        return get(uuid).bingoMessages();
    }

    /** Keep a hidden prefix from flashing in TAB while a session loads. */
    public boolean isPrefixVisible(UUID uuid) {
        Session session = sessions.get(uuid);
        PlayerSettings settings = session == null ? null : session.settings;
        return settings != null && settings.showPrefix();
    }

    public boolean isCoordinateHudEnabled(UUID uuid) {
        return get(uuid).coordinateHud();
    }

    /**
     * Whether this player's record has been resolved yet (loaded from Redis,
     * or seeded with defaults when Redis is unavailable). Callers that would
     * otherwise act on the {@link PlayerSettings#DEFAULTS} fallback — e.g. the
     * settings screen, which must not show/save a stale default over a real
     * stored value — should wait until this returns true.
     */
    public boolean isLoaded(UUID uuid) {
        Session session = sessions.get(uuid);
        return session != null && session.settings != null;
    }

    /**
     * Updates a player's phantom mode: mutates the in-memory cache immediately
     * and flushes the new value to Redis on an async task. Safe to call from
     * the main thread (the command / dialog path).
     */
    public void setPhantomMode(UUID uuid, PhantomMode mode) {
        update(uuid, current -> current.withPhantomMode(mode));
    }

    public void setMentionPings(UUID uuid, boolean value) {
        update(uuid, current -> current.withMentionPings(value));
    }

    public void setAcceptingMessages(UUID uuid, boolean value) {
        update(uuid, current -> current.withAcceptMessages(value));
    }

    public void setLocatorBar(UUID uuid, boolean value) {
        update(uuid, current -> current.withLocatorBar(value));
    }

    public void setBingoMessages(UUID uuid, boolean value) {
        update(uuid, current -> current.withBingoMessages(value));
    }

    public void setShowPrefix(UUID uuid, boolean value) {
        update(uuid, current -> current.withShowPrefix(value));
    }

    public void setCoordinateHud(UUID uuid, boolean value) {
        update(uuid, current -> current.withCoordinateHud(value));
    }

    private void update(UUID uuid, java.util.function.UnaryOperator<PlayerSettings> change) {
        Session session = sessions.get(uuid);
        if (session == null) return;
        if (!plugin.getServer().isPrimaryThread()) {
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (sessions.get(uuid) == session) update(uuid, change);
            });
            return;
        }
        PlayerSettings updated = change.apply(get(uuid));
        if (updated.equals(session.settings)) return;
        apply(uuid, session, updated);
        persist(uuid, session, updated);
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        Session session = new Session();
        sessions.put(id, session);
        load(List.of(new Pending(id, session, null)));
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        sessions.remove(event.getPlayer().getUniqueId());
    }

    private void primeOnlinePlayers(boolean connected) {
        if (jedisPool == null) return;
        var pending = new ArrayList<Pending>();
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            UUID id = player.getUniqueId();
            Session session = sessions.computeIfAbsent(id, ignored -> new Session());
            if (connected) pending.add(new Pending(id, session, session.settings));
            else if (session.settings == null) apply(id, session, UNAVAILABLE);
        }
        if (!pending.isEmpty()) load(pending);
    }

    /** One Redis round trip for a reload/reconnect. Discard reads from old sessions or before a toggle. */
    private void load(List<Pending> pending) {
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            JedisPool pool = jedisPool;
            if (pool == null || pool.isClosed()) return;
            var loaded = new ArrayList<PlayerSettings>(pending.size());
            try (Jedis jedis = pool.getResource()) {
                String[] ids = pending.stream().map(request -> request.id().toString()).toArray(String[]::new);
                for (String json : jedis.hmget(HASH_KEY, ids)) {
                    try {
                        loaded.add(json == null ? UNAVAILABLE
                                : PlayerSettings.fromJson(JsonParser.parseString(json).getAsJsonObject()));
                    } catch (RuntimeException e) {
                        loaded.add(UNAVAILABLE);
                        plugin.getLogger().fine("Ignoring malformed player settings");
                    }
                }
                if (redisFailureLogged) plugin.getLogger().info("Player settings Redis connection recovered.");
                redisFailureLogged = false;
            } catch (Exception e) {
                if (!redisFailureLogged) {
                    plugin.getLogger().warning("Player settings Redis unavailable: " + e.getMessage());
                    redisFailureLogged = true;
                }
            }
            if (pool != jedisPool) return;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                for (int i = 0; i < pending.size(); i++) {
                    Pending request = pending.get(i);
                    if (request.session().settings != request.previous()) continue;
                    if (i < loaded.size()) apply(request.id(), request.session(), loaded.get(i));
                    else if (request.previous() == null) apply(request.id(), request.session(), UNAVAILABLE);
                }
            });
        });
    }

    private void apply(UUID uuid, Session session, PlayerSettings settings) {
        if (sessions.get(uuid) != session || settings.equals(session.settings)) return;
        session.settings = settings;
        for (SettingsListener listener : listeners) {
            try {
                listener.onSettingsChanged(uuid, settings);
            } catch (Exception e) {
                plugin.getLogger().fine("Settings listener failed for " + uuid + ": " + e.getMessage());
            }
        }
    }

    /**
     * Publishes a change request to the proxy on an async task. The proxy owns
     * the canonical copy (Postgres) and the Redis hash; we only ask it to store
     * the new value. The origin identifies this session in the reply.
     */
    private void persist(UUID uuid, Session session, PlayerSettings settings) {
        if (jedisPool == null) {
            return;
        }
        JsonObject envelope = settings.toJson();
        envelope.addProperty("uuid", uuid.toString());
        envelope.addProperty("origin", session.origin);
        String payload = envelope.toString();
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            // Re-read the pool on the worker thread: shutdown() (e.g. a reload)
            // may have closed it between scheduling and running this task.
            JedisPool pool = jedisPool;
            if (pool == null || pool.isClosed()) {
                return;
            }
            // Only workers take this lock. A newer full snapshot supersedes a queued one.
            synchronized (session) {
                if (session.settings != settings) return;
                try (Jedis jedis = pool.getResource()) {
                    jedis.publish(SET_CHANNEL, payload);
                } catch (Exception e) {
                    plugin.getLogger().warning("Failed to publish settings for " + uuid + ": " + e.getMessage());
                }
            }
        });
    }
}
