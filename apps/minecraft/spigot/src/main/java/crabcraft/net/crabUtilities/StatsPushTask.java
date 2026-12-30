package crabcraft.net.crabUtilities;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import crabcraft.net.crabUtilities.awards.EatingAwardSnapshot;
import crabcraft.net.crabUtilities.awards.EatingAwardTracker;
import crabcraft.net.crabUtilities.awards.HarvestAwardTracker;
import crabcraft.net.crabUtilities.awards.SavedPlayerData;
import crabcraft.net.crabUtilities.redis.RedisPools;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Periodically scans the Minecraft level's saved player data and publishes
 * changed snapshots to Redis so the Velocity proxy can compute award scores
 * and persist them.
 *
 * <p>Snapshots online XP levels on the server thread, then scans saved data
 * asynchronously every {@code stats-push.interval-minutes} (config, default 5)
 * plus once on plugin enable. Skips unchanged players, so steady-state traffic
 * is proportional to active players, not total player count.
 *
 * <p>Payload on channel {@code crabutilities:stats-push}:
 * <pre>{
 *   "scanStartedAt":&lt;epoch milliseconds&gt;,
 *   "uuid":"&lt;uuid&gt;",
 *   "stats":&lt;raw contents&gt;,
 *   "custom":{"xp_level":42,"eat_veggie":0},
 *   "eating":{"eat_meat":{"trackingStartedAt":1000,"capturedAt":2000,"meals":3}}
 * }</pre>
 * The {@code custom} object is optional. XP level comes from Paper for online
 * players and falls back to the latest complete player-data save for offline
 * players. The optional {@code eating} object includes cumulative meal counters
 * even when their historical totals are pending.
 */
public class StatsPushTask {

    private static final String CHANNEL = "crabutilities:stats-push";
    private static final long TICKS_PER_MINUTE = 20L * 60L;

    private final CrabUtilities plugin;
    private final boolean enabled;
    private final long intervalMinutes;
    private final File statsDir;
    private final File advancementsDir;
    private final File playerDataDir;

    private JedisPool jedisPool;
    private BukkitTask task;
    // Paper saves progress separately. A criteria change during an upgrade
    // can rewrite advancements without touching either of the other files.
    record SaveTimes(long stats, long playerData, long advancements) {
        static SaveTimes read(File stats, File playerData, File advancements) {
            return new SaveTimes(stats.lastModified(), playerData.lastModified(), advancements.lastModified());
        }
    }

    private record Published(SaveTimes times, Snapshot scores) {}

    record Snapshot(Integer xp, Map<String, EatingAwardSnapshot> meals, Map<String, Long> harvest) {
        boolean changedFrom(Snapshot previous) {
            return hasLiveXpLevelChanged(xp, previous.xp)
                    || hasLiveEatingScoresChanged(meals, previous.meals)
                    || hasLiveHarvestScoresChanged(harvest, previous.harvest);
        }
    }

    private final Map<String, Published> lastSeen = new HashMap<>();
    private final AtomicBoolean scanRunning = new AtomicBoolean();
    private volatile boolean redisFailureLogged;
    private boolean missingSubscriberLogged;

    public StatsPushTask(CrabUtilities plugin) {
        this.plugin = plugin;
        this.enabled = plugin.getConfig().getBoolean("stats-push.enabled");
        this.intervalMinutes = Math.max(1L,
                plugin.getConfig().getLong("stats-push.interval-minutes", 5L));
        Path playersDirectory = playerStorageDirectory(plugin.getServer().getLevelDirectory());
        this.statsDir = playersDirectory.resolve("stats").toFile();
        this.advancementsDir = playersDirectory.resolve("advancements").toFile();
        this.playerDataDir = playersDirectory.resolve("data").toFile();
    }

    static Path playerStorageDirectory(Path levelDirectory) {
        return levelDirectory.resolve("players");
    }

    public void start() {
        if (!enabled) {
            plugin.getLogger().info("Stats push disabled in config.yml");
            return;
        }
        jedisPool = RedisPools.open(plugin.getConfig(), 2);

        long intervalTicks = TICKS_PER_MINUTE * intervalMinutes;
        this.task = Bukkit.getScheduler().runTaskTimer(
                plugin, this::startScan, 0L, intervalTicks);
        plugin.getLogger().info(
                "Stats push scheduled every " + intervalMinutes + " minute(s) on channel " + CHANNEL
                        + "; Redis will be retried asynchronously if unavailable.");
    }

    private void startScan() {
        if (!scanRunning.compareAndSet(false, true)) return;

        // Velocity can discard an entire old scan even if a season changes mid-publish.
        long scanStartedAt = System.currentTimeMillis();
        Map<String, Snapshot> online = new HashMap<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            String uuid = player.getUniqueId().toString();
            Map<String, EatingAwardSnapshot> meals;
            Map<String, Long> harvest;
            try {
                meals = EatingAwardTracker.snapshots(player);
            } catch (RuntimeException e) {
                meals = Map.of();
                plugin.getLogger().warning("Could not read eating progress for " + uuid + ": " + e.getMessage());
            }
            try {
                harvest = HarvestAwardTracker.scores(player);
            } catch (RuntimeException e) {
                harvest = Map.of();
                plugin.getLogger().warning("Could not read harvest progress for " + uuid + ": " + e.getMessage());
            }
            online.put(uuid, new Snapshot(player.getLevel(), meals, harvest));
        }

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                scan(online, scanStartedAt);
            } finally {
                scanRunning.set(false);
            }
        });
    }

    private void scan(Map<String, Snapshot> online, long scanStartedAt) {
        JedisPool pool = jedisPool;
        if (pool == null || pool.isClosed()) return;
        if (!statsDir.isDirectory()) return;

        File[] files = statsDir.listFiles((dir, name) -> name.endsWith(".json"));
        if (files == null) return;

        int pushed = 0;
        try (Jedis jedis = pool.getResource()) {
            if (redisFailureLogged) {
                plugin.getLogger().info("Stats push Redis connection recovered.");
                redisFailureLogged = false;
            }
            for (File file : files) {
                if (pool.isClosed()) break;
                String uuid = file.getName().substring(0, file.getName().length() - ".json".length());
                File playerDataFile = new File(playerDataDir, uuid + ".dat");
                File advFile = new File(advancementsDir, file.getName());
                SaveTimes times = SaveTimes.read(file, playerDataFile, advFile);
                Published previous = lastSeen.get(uuid);
                Snapshot live = online.get(uuid);
                if (previous != null && previous.times.equals(times)
                        && (live == null || !live.changedFrom(previous.scores))) {
                    continue;
                }

                JsonObject stats;
                try (var reader = Files.newBufferedReader(file.toPath())) {
                    stats = JsonParser.parseReader(reader).getAsJsonObject();
                } catch (IOException | RuntimeException e) {
                    plugin.getLogger().warning("Skipping unreadable stats file " + file.getName());
                    continue;
                }

                JsonObject envelope = new JsonObject();
                envelope.addProperty("scanStartedAt", scanStartedAt);
                envelope.addProperty("uuid", uuid);
                envelope.add("stats", stats);

                Snapshot scores = resolveSnapshot(live, playerDataFile.toPath(), stats, times.stats());
                JsonObject custom = new JsonObject();
                if (scores.xp != null) custom.addProperty("xp_level", scores.xp);
                EatingAwardTracker.confirmedScores(scores.meals).forEach(custom::addProperty);
                JsonObject eating = new JsonObject();
                scores.meals.forEach((award, snapshot) -> eating.add(award, snapshot.toJson()));
                if (!eating.isEmpty()) envelope.add("eating", eating);
                scores.harvest.forEach(custom::addProperty);
                if (!custom.isEmpty()) envelope.add("custom", custom);

                if (times.advancements() != 0L) {
                    try (var reader = Files.newBufferedReader(advFile.toPath())) {
                        JsonObject advJson = JsonParser.parseReader(reader).getAsJsonObject();
                        // Strip recipe unlocks — they bloat the payload and aren't real advancements
                        advJson.keySet().removeIf(k -> k.startsWith("minecraft:recipes/"));
                        envelope.add("advancements", advJson);
                    } catch (Exception e) {
                        // Advancement read failure is non-fatal; just skip it
                        plugin.getLogger().fine("Could not read advancements for " + uuid + ": " + e.getMessage());
                    }
                }

                // Redis Pub/Sub does not buffer messages while Velocity is
                // starting. Leave unobserved saves eligible for the next scan.
                if (jedis.publish(CHANNEL, envelope.toString()) == 0) {
                    if (!missingSubscriberLogged) {
                        plugin.getLogger().warning("No subscriber on " + CHANNEL + ". Retrying on the next scan.");
                        missingSubscriberLogged = true;
                    }
                    break;
                }
                missingSubscriberLogged = false;
                lastSeen.put(uuid, new Published(times, scores));
                pushed++;
            }
        } catch (Exception e) {
            if (!redisFailureLogged) {
                plugin.getLogger().warning("Stats push Redis unavailable; will retry on the next scan: "
                        + e.getMessage());
                redisFailureLogged = true;
            }
            return;
        }

        if (pushed > 0) {
            plugin.getLogger().info("Pushed " + pushed + " stats update(s).");
        }
    }

    static Snapshot resolveSnapshot(Snapshot live, Path file, JsonObject stats, long statsTime) {
        if (live != null) return live;
        SavedPlayerData data = SavedPlayerData.read(file);
        return new Snapshot(data.xpLevel().orElse(null),
                EatingAwardTracker.snapshots(data, stats, statsTime), HarvestAwardTracker.scores(data));
    }

    static boolean hasLiveXpLevelChanged(Integer liveXpLevel, Integer previousXpLevel) {
        return liveXpLevel != null && !liveXpLevel.equals(previousXpLevel);
    }

    static boolean hasLiveEatingScoresChanged(Map<String, EatingAwardSnapshot> liveScore,
                                             Map<String, EatingAwardSnapshot> previousScore) {
        return liveScore != null && (previousScore == null || !liveScore.keySet().equals(previousScore.keySet())
                || liveScore.entrySet().stream().anyMatch(entry -> !entry.getValue().sameProgress(previousScore.get(entry.getKey()))));
    }

    static boolean hasLiveHarvestScoresChanged(Map<String, Long> liveScore, Map<String, Long> previousScore) {
        return liveScore != null && !liveScore.equals(previousScore);
    }

    public void shutdown() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        if (jedisPool != null && !jedisPool.isClosed()) {
            try {
                jedisPool.close();
            } catch (NoClassDefFoundError ignored) {}
            jedisPool = null;
        }
    }
}
