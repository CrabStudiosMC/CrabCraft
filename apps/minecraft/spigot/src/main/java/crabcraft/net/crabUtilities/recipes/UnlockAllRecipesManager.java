package crabcraft.net.crabUtilities.recipes;

import crabcraft.net.crabUtilities.CrabUtilities;
import net.minecraft.world.item.crafting.RecipeMap;
import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.craftbukkit.CraftServer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.view.StonecutterView;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Discover enabled custom recipes, or every recipe when unlock-all is enabled. */
public class UnlockAllRecipesManager implements Listener {
    private final CrabUtilities plugin;
    private final CustomRecipes custom = new CustomRecipes();
    private Set<NamespacedKey> customKeys = Set.of();
    private Set<NamespacedKey> cachedKeys;

    public UnlockAllRecipesManager(CrabUtilities plugin) {
        this.plugin = plugin;
    }

    private RecipeMap registry() {
        return ((CraftServer) plugin.getServer()).getServer().getRecipeManager().recipes;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        discover(event.getPlayer());
    }

    // The stonecutter caches a selected result by material. Swapping in a
    // custom stack of the same type can bypass the initial exact-choice test.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onStonecutterResult(InventoryClickEvent event) {
        if (event.getRawSlot() != 1 || !(event.getView() instanceof StonecutterView cutter)) return;
        var input = cutter.getTopInventory().getInputItem();
        int index = cutter.getSelectedRecipeIndex();
        if (input == null || index < 0 || !input.hasItemMeta()) return;
        var recipes = cutter.getRecipes();
        if (index >= recipes.size()) return;
        var recipe = recipes.get(index);
        if (customKeys.contains(recipe.getKey()) && !recipe.getInputChoice().test(input)) {
            event.setCancelled(true);
        }
    }

    public void refresh() {
        customKeys = custom.sync(plugin.getServer(), registry(), RecipeCatalog.enabled(plugin.getConfig()));
        cachedKeys = null;
        plugin.getServer().getOnlinePlayers().forEach(this::discover);
    }

    public void shutdown() {
        customKeys = custom.sync(plugin.getServer(), registry(), Map.of());
        cachedKeys = null;
    }

    private void discover(Player player) {
        if (cachedKeys == null) {
            cachedKeys = customKeys;
            if (plugin.getConfig().getBoolean("tweaks.unlock-all-recipes.enabled", false)) {
                var keys = new HashSet<>(customKeys);
                plugin.getServer().recipeIterator().forEachRemaining(recipe -> {
                    if (recipe instanceof Keyed keyed) keys.add(keyed.getKey());
                });
                cachedKeys = Set.copyOf(keys);
            }
        }
        if (!cachedKeys.isEmpty()) player.discoverRecipes(cachedKeys);
    }
}
