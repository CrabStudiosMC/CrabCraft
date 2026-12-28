package crabcraft.net.crabUtilities.recipes;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.crafting.RecipeCache;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeMap;
import net.minecraft.world.level.block.CrafterBlock;
import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.craftbukkit.util.CraftNamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.view.StonecutterView;

import java.lang.ref.Reference;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Reconciles only our own registrations. Paper rebuilds client recipe data once per batch. */
final class CustomRecipes {
    private final Map<NamespacedKey, RecipeHolder<?>> owned = new HashMap<>();

    Set<NamespacedKey> sync(Server server, RecipeMap registry, Map<NamespacedKey, Recipe> wanted) {
        // Bukkit returns a new wrapper on each lookup. Holder identity detects another
        // plugin replacing one of our keys, even with an identical recipe.
        owned.entrySet().removeIf(entry -> registry.byKey(entry.getValue().id()) != entry.getValue());
        var removed = new HashSet<>(owned.keySet());
        removed.removeAll(wanted.keySet());
        if (!removed.isEmpty()) {
            // Undiscovery needs the old display IDs, before removing the recipes.
            for (Player player : server.getOnlinePlayers()) {
                closeStaleMenu(player, removed);
                player.undiscoverRecipes(removed);
            }
            server.removeRecipes(removed);
            owned.keySet().removeAll(removed);
        }

        var additions = new LinkedHashMap<NamespacedKey, Recipe>();
        wanted.forEach((key, recipe) -> {
            if (owned.containsKey(key)) return;
            if (server.hasRecipe(key)) {
                server.getLogger().warning("Skipping occupied recipe key " + key);
            } else {
                additions.put(key, recipe);
            }
        });
        if (!additions.isEmpty()) {
            server.addRecipes(additions.values());
            for (var key : additions.keySet()) {
                var holder = registry.byKey(CraftNamespacedKey.toResourceKey(Registries.RECIPE, key));
                if (holder != null) owned.put(key, holder);
            }
        }
        if (removed.stream().anyMatch(CustomRecipes::isGlass)
                || additions.keySet().stream().anyMatch(CustomRecipes::isGlass)) {
            invalidateCrafterCache(server);
        }
        return Set.copyOf(owned.keySet());
    }

    private static boolean isGlass(NamespacedKey key) {
        return key.getKey().startsWith("redye/");
    }

    private static void closeStaleMenu(Player player, Set<NamespacedKey> removed) {
        var view = player.getOpenInventory();
        boolean stale = switch (view) {
            case StonecutterView cutter -> cutter.getRecipes().stream()
                    .anyMatch(recipe -> removed.contains(recipe.getKey()));
            default -> view.getTopInventory() instanceof CraftingInventory grid
                    && grid.getRecipe() instanceof Keyed recipe && removed.contains(recipe.getKey());
        };
        if (stale) player.closeInventory();
    }

    // 26.3 and 26.4.1 cache both hits and misses across Paper's in-place recipe
    // updates. Invalidate the weak manager reference so vanilla refreshes on next use.
    private static void invalidateCrafterCache(Server server) {
        try {
            var cache = CrafterBlock.class.getDeclaredField("RECIPE_CACHE");
            cache.setAccessible(true);
            var manager = RecipeCache.class.getDeclaredField("cachedRecipeManager");
            manager.setAccessible(true);
            ((Reference<?>) manager.get(cache.get(null))).clear();
        } catch (ReflectiveOperationException | RuntimeException e) {
            server.getLogger().warning("Could not invalidate cached crafter recipes: " + e);
        }
    }
}
