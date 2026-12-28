package crabcraft.net.crabUtilities.xpclumps;

import com.destroystokyo.paper.event.entity.ExperienceOrbMergeEvent;
import crabcraft.net.crabUtilities.CrabUtilities;
import org.bukkit.craftbukkit.entity.CraftExperienceOrb;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntitySpawnEvent;

/** Reduces XP entity counts by folding nearby orbs into each newly spawned orb. */
public final class ExperienceClumpListener implements Listener {
    private static final double SEARCH_RADIUS = 3D;

    private final CrabUtilities plugin;

    public ExperienceClumpListener(CrabUtilities plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntitySpawn(EntitySpawnEvent event) {
        if (event.getEntity() instanceof ExperienceOrb spawnedOrb
                && plugin.getConfig().getBoolean("tweaks.pvp-clumps.enabled", false)) {
            mergeNearbyOrbs(spawnedOrb);
        }
    }

    static void mergeNearbyOrbs(ExperienceOrb destination) {
        if (destination instanceof CraftExperienceOrb craft) {
            // Filter before creating Bukkit wrappers for unrelated mobs and drops at farms.
            var orb = craft.getHandle();
            int limit = orb.level().paperConfig().entities.behavior.experienceMergeMaxValue;
            if (limit > 0 && destination.getExperience() >= limit) return;
            for (var nearby : orb.level().getEntitiesOfClass(net.minecraft.world.entity.ExperienceOrb.class,
                    orb.getBoundingBox().inflate(SEARCH_RADIUS))) {
                if (nearby != orb && !nearby.isRemoved()) {
                    merge(destination, (ExperienceOrb) nearby.getBukkitEntity(), limit);
                }
            }
            return;
        }
        for (Entity entity : destination.getNearbyEntities(SEARCH_RADIUS, SEARCH_RADIUS, SEARCH_RADIUS)) {
            if (entity instanceof ExperienceOrb nearby && nearby != destination) merge(destination, nearby, -1);
        }
    }

    static void merge(ExperienceOrb destination, ExperienceOrb nearby, int limit) {
        // Vanilla awards the value once per pickup in the stack. Paper only merges equal counts.
        if (destination.getCount() != nearby.getCount()) return;
        long total = (long) destination.getExperience() + nearby.getExperience();
        if (total > Integer.MAX_VALUE || (limit > 0 && total > limit)) return;
        if (ExperienceOrbMergeEvent.getHandlerList().getRegisteredListeners().length != 0
                && !new ExperienceOrbMergeEvent(destination, nearby).callEvent()) return;
        destination.setExperience((int) total);
        nearby.remove();
    }
}
