package crabcraft.net.crabUtilities.tags;

import com.google.gson.Gson;
import com.nexomc.nexo.NexoPlugin;
import com.nexomc.nexo.api.events.resourcepack.NexoPackFinishedEvent;
import com.nexomc.nexo.glyphs.Glyph;
import crabcraft.net.crabUtilities.CrabUtilities;
import crabcraft.net.crabUtilities.redis.RedisPools;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.scheduler.BukkitTask;
import redis.clients.jedis.JedisPool;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** The only tag class linking directly against Nexo. */
final class NexoTagGlyphBridge implements TagGlyphs, Listener {
    private static final Gson GSON = new Gson();
    private final CrabUtilities plugin;
    private final Supplier<String> backend;
    private final JedisPool pool;
    private final BukkitTask task;
    private volatile long nextPublish;
    private volatile boolean publishing;

    NexoTagGlyphBridge(CrabUtilities plugin) {
        this.plugin = plugin;
        this.backend = plugin.backendName("backend-name");
        Bukkit.getPluginManager().registerEvents(this, plugin);
        pool = RedisPools.open(plugin.getConfig(), 1);
        // During startup Velocity may still be discovering this backend's name.
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::refresh, 20L, 100L);
    }

    @Override
    public Component preview(String glyphId) {
        Glyph glyph = NexoPlugin.instance().fontManager().glyphFromID(glyphId);
        return glyph == null ? null : glyph.glyphComponent().color(NamedTextColor.WHITE);
    }

    @EventHandler
    public void onPackFinished(NexoPackFinishedEvent event) {
        nextPublish = 0;
    }

    private void refresh() {
        long now = Instant.now().getEpochSecond();
        if (publishing || now < nextPublish) return;
        String name = backend.get();
        if (name.isBlank()) return;
        nextPublish = now + 60;
        // Keep Nexo access on the server thread. Only copy identifiers across threads.
        List<String> ids;
        try {
            ids = NexoPlugin.instance().fontManager().glyphs().stream().map(Glyph::getId).toList();
        } catch (LinkageError | RuntimeException error) {
            plugin.getLogger().warning("Could not read the Nexo glyph catalogue: " + error.getMessage());
            return;
        }
        if (ids.isEmpty()) return;
        publishing = true;
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                var valid = ids.stream().filter(TagCache::validGlyphId).distinct().sorted().toList();
                if (valid.isEmpty() || pool.isClosed()) return;
                String json = GSON.toJson(Map.of("glyph_ids", valid, "updated_at", now));
                try (var redis = pool.getResource()) {
                    redis.hset("crabcraft:tags:glyphs", name, json);
                }
            } catch (RuntimeException error) {
                if (!pool.isClosed()) plugin.getLogger().warning("Could not publish the Nexo glyph catalogue: " + error.getMessage());
            } finally {
                publishing = false;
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
