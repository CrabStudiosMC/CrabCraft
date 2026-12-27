package crabcraft.net.crabUtilities.redis;

import crabcraft.net.crabUtilities.LoginStreakCache;
import crabcraft.net.crabUtilities.settings.PlayerSettings;
import crabcraft.net.crabUtilities.settings.PlayerSettingsService;
import net.kyori.adventure.text.Component;
import org.bukkit.Server;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import redis.clients.jedis.JedisPool;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Control Bukkit task ordering while the services use real Redis connections. */
final class RedisPlayerCacheChecks {
    private final LinkedBlockingQueue<Runnable> main = new LinkedBlockingQueue<>();
    private final LinkedBlockingQueue<Runnable> async = new LinkedBlockingQueue<>();
    private final UUID id = UUID.randomUUID();
    private final Player player = player(id);
    private final Player other = player(UUID.randomUUID());

    static void verify(YamlConfiguration config, JedisPool pool) throws Exception {
        var test = new RedisPlayerCacheChecks();
        var plugin = test.plugin(config);
        test.settings(plugin, pool);
        test.streaks(plugin, pool);
    }

    private void settings(Plugin plugin, JedisPool pool) throws Exception {
        var service = new PlayerSettingsService(plugin);
        var events = new AtomicInteger();
        var mainThread = Thread.currentThread();
        service.addListener((id, settings) -> {
            check(Thread.currentThread() == mainThread, "Bukkit listener called from subscriber");
            events.incrementAndGet();
        });
        try (var jedis = pool.getResource()) {
            String value = PlayerSettings.DEFAULTS.withCoordinateHud(true).toJson().toString();
            jedis.hset(PlayerSettingsService.HASH_KEY, id.toString(), value);
            service.start();
            next(main);
            next(async);
            next(main);
            check(events.get() == 2 && service.isCoordinateHudEnabled(id)
                    && service.get(other.getUniqueId()).equals(PlayerSettings.DEFAULTS), "startup batch lost a player");
            check(async.isEmpty() && jedis.info("commandstats").contains("cmdstat_hmget:calls=1,"),
                    "startup did not use one shared HMGET");
            var update = PlayerSettings.DEFAULTS.toJson();
            UUID remote = UUID.randomUUID();
            update.addProperty("uuid", remote.toString());
            jedis.publish(PlayerSettingsService.UPDATE_CHANNEL, update.toString());
            update.addProperty("uuid", id.toString());
            jedis.publish(PlayerSettingsService.UPDATE_CHANNEL, update.toString());
            next(main);
            check(!service.isLoaded(remote) && !service.isCoordinateHudEnabled(id), "wrong session updated");

            var quit = new PlayerQuitEvent(player, (Component) null, PlayerQuitEvent.QuitReason.DISCONNECTED);
            service.onPlayerQuit(quit);
            service.onPlayerJoin(new PlayerJoinEvent(player, (Component) null));
            next(async);
            service.onPlayerQuit(quit);
            next(main);
            check(!service.isLoaded(id) && events.get() == 3, "late read restored a departed session");

            service.onPlayerJoin(new PlayerJoinEvent(player, (Component) null));
            next(async);
            service.setMentionPings(id, false);
            next(main);
            check(!service.isMentionPingsEnabled(id) && !service.isCoordinateHudEnabled(id),
                    "old read overwrote a newer local change");
            next(async);
        } finally {
            service.shutdown();
        }
        check(!service.isLoaded(id), "settings cache lived past shutdown");
    }

    private void streaks(Plugin plugin, JedisPool pool) throws Exception {
        var service = new LoginStreakCache(plugin);
        try (var jedis = pool.getResource()) {
            String value = "{\"uuid\":\"" + id + "\",\"current_streak\":9,\"last_login_at\":123}";
            jedis.hset(LoginStreakCache.HASH_KEY, id.toString(), value);
            service.start();
            next(main);
            next(async);
            check(service.get(id).currentStreak == 9 && service.snapshot().size() == 1,
                    "missing or unresolved streak shown");
            service.onPlayerQuit(new PlayerQuitEvent(player, (Component) null, PlayerQuitEvent.QuitReason.DISCONNECTED));
            check(service.get(id) == null, "quit retained a streak");
        } finally {
            service.shutdown();
        }
    }

    private Plugin plugin(YamlConfiguration config) {
        var log = Logger.getAnonymousLogger();
        log.setLevel(Level.OFF);
        var scheduler = proxy(BukkitScheduler.class, (name, args) -> {
            switch (name) {
                case "runTask" -> main.add((Runnable) args[1]);
                case "runTaskAsynchronously" -> async.add((Runnable) args[1]);
                default -> throw new AssertionError(name);
            }
            return null;
        });
        var server = proxy(Server.class, (name, args) -> switch (name) {
            case "getScheduler" -> scheduler;
            case "getOnlinePlayers" -> List.of(player, other);
            case "isPrimaryThread" -> true;
            default -> throw new AssertionError(name);
        });
        return proxy(Plugin.class, (name, args) -> switch (name) {
            case "getLogger" -> log;
            case "getConfig" -> config;
            case "getServer" -> server;
            default -> throw new AssertionError(name);
        });
    }

    private static Player player(UUID id) {
        return proxy(Player.class, (name, args) -> {
            if (name.equals("getUniqueId")) return id;
            throw new AssertionError(name);
        });
    }

    private static <T> T proxy(Class<T> type, BiFunction<String, Object[], Object> call) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                (instance, method, args) -> call.apply(method.getName(), args)));
    }

    private static void next(LinkedBlockingQueue<Runnable> tasks) throws Exception {
        Runnable next = tasks.poll(5, TimeUnit.SECONDS);
        check(next != null, "expected Bukkit callback missing");
        next.run();
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
