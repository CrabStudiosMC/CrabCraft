package crabcraft.net.crabUtilities.builderstick;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Crafter;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockCookEvent;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.FurnaceBurnEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.inventory.PrepareGrindstoneEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/** Inert vanilla backing. Also prevent consumption by custom recipes and workstations. */
public final class BuilderItem implements Listener {
    static final Material MATERIAL = Material.RECOVERY_COMPASS;
    // NexoItems.idFromItem reads this key. Read it even when Nexo isn't loaded,
    // so retired prototypes and items on a disabled backend remain protected.
    private static final NamespacedKey NEXO_ID = new NamespacedKey("nexo", "id");

    static boolean matches(ItemStack item) {
        if (item == null || (item.getType() != MATERIAL && item.getType() != Material.DEBUG_STICK)) return false;
        return BuilderStickListener.ITEM_ID.equals(
                item.getPersistentDataContainer().get(NEXO_ID, PersistentDataType.STRING));
    }

    private static boolean containsStick(ItemStack... items) {
        for (ItemStack item : items) {
            if (matches(item)) return true;
        }
        return false;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepare(PrepareItemCraftEvent event) {
        var inv = event.getInventory();
        if (inv.getResult() != null && containsStick(inv.getMatrix())) inv.setResult(null);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (containsStick(event.getInventory().getMatrix())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCrafter(CrafterCraftEvent event) {
        if (event.getBlock().getState() instanceof Crafter crafter
                && containsStick(crafter.getInventory().getContents())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBurn(FurnaceBurnEvent event) {
        if (matches(event.getFuel())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCook(BlockCookEvent event) {
        if (matches(event.getSource())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onAnvil(PrepareAnvilEvent event) {
        var inv = event.getInventory();
        if (containsStick(inv.getFirstItem(), inv.getSecondItem())) event.setResult(null);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onGrindstone(PrepareGrindstoneEvent event) {
        var inv = event.getInventory();
        if (containsStick(inv.getUpperItem(), inv.getLowerItem())) event.setResult(null);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onSmithing(PrepareSmithingEvent event) {
        var inv = event.getInventory();
        if (containsStick(inv.getInputTemplate(), inv.getInputEquipment(), inv.getInputMineral())) {
            event.setResult(null);
        }
    }
}
