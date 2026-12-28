package crabcraft.net.crabUtilities;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import crabcraft.net.crabUtilities.redis.RedisPools;
import crabcraft.net.crabUtilities.redis.RedisSubscription;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;

import java.util.Map;
import java.util.UUID;

public class NicknameSync implements Listener {

    private static final String HASH_KEY = "crabutilities:nicknames";
    private static final String UPDATE_CHANNEL = "crabutilities:nicknames-updates";

    private final CrabUtilities plugin;
    private volatile JedisPool jedisPool;
    private RedisSubscription subscription;

    public NicknameSync(CrabUtilities plugin) {
        this.plugin = plugin;
    }

    public void start() {
        jedisPool = RedisPools.open(plugin.getConfig(), 2);
        JedisPool pool = jedisPool;
        subscription = new RedisSubscription(pool, plugin.getLogger(),
                message -> ingest(pool, message), connected -> {
                    if (connected) syncAll(pool);
                }, UPDATE_CHANNEL);
        plugin.getLogger().info("Nickname Redis sync started; Redis will be retried asynchronously if unavailable.");
    }

    public void shutdown() {
        if (subscription != null) subscription.close();
        if (jedisPool != null && !jedisPool.isClosed()) {
            try { jedisPool.close(); } catch (NoClassDefFoundError ignored) {}
            jedisPool = null;
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerJoin(PlayerJoinEvent event) {
        applyDisplayName(event.getPlayer());
    }

    private void syncAll(JedisPool pool) {
        Map<String, String> stored;
        try (Jedis jedis = pool.getResource()) {
            stored = jedis.hgetAll(HASH_KEY);
        }
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (jedisPool != pool) return;
            stored.forEach((id, raw) -> {
                try {
                    NicknameComponentResolver.cacheNickname(UUID.fromString(id), raw);
                } catch (IllegalArgumentException e) {
                    plugin.getLogger().fine("Ignoring invalid nickname UUID: " + id);
                }
            });
            for (Player player : plugin.getServer().getOnlinePlayers()) {
                applyDisplayName(player);
            }
            plugin.refreshMentionAutocomplete();
        });
    }

    private void applyNickname(JedisPool pool, UUID uuid, String raw) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (jedisPool != pool) return;
            NicknameComponentResolver.cacheNickname(uuid, raw);
            Player target = plugin.getServer().getPlayer(uuid);
            if (target == null || !target.isOnline()) return;
            applyDisplayName(target);
            plugin.refreshMentionAutocomplete();
        });
    }

    static void applyDisplayName(Player player) {
        Component nickname = NicknameComponentResolver.forPlayer(player);
        Component displayName = nickname == null ? Component.text(player.getName()) : nickname;
        player.displayName(displayName);
        player.playerListName(displayName);
    }

    private void ingest(JedisPool pool, String json) {
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            UUID uuid = UUID.fromString(obj.get("uuid").getAsString());
            String raw = obj.has("raw") && !obj.get("raw").isJsonNull()
                    ? obj.get("raw").getAsString()
                    : "";
            applyNickname(pool, uuid, raw);
        } catch (Exception e) {
            plugin.getLogger().fine("Bad nickname update payload: " + e.getMessage());
        }
    }
}
