package crabcraft.net.crabUtilities.builderstick;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemInstance;
import net.minecraft.world.level.block.entity.BrushableBlockEntity;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.BrushableBlock;
import org.bukkit.block.data.Brushable;
import org.bukkit.craftbukkit.block.CraftBlock;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;

/** The block entity itself stores the final outcome, including losses. No player or position cache. */
public final class BuilderArchaeology implements Listener {
    private final JavaPlugin plugin;
    private final BuilderStickListener stick;
    private final NamespacedKey placed;
    private final NamespacedKey savedLoot;
    private final MethodHandle unpack;

    public BuilderArchaeology(JavaPlugin plugin, BuilderStickListener stick) {
        this.plugin = plugin;
        this.stick = stick;
        placed = new NamespacedKey(plugin, "archaeology_placed");
        savedLoot = new NamespacedKey(plugin, "archaeology_original");
        unpack = findUnpack();
    }

    // On 26.4.1 Paper calls EntityChangeBlockEvent immediately before unpacking the loot table.
    // Use that very method to preserve the seed, player, tool, luck and advancement trigger.
    // Let vanilla run unmodified if a future server changes the signature.
    private MethodHandle findUnpack() {
        try {
            var lookup = MethodHandles.privateLookupIn(BrushableBlockEntity.class, MethodHandles.lookup());
            return lookup.findVirtual(BrushableBlockEntity.class, "unpackLootTable",
                    MethodType.methodType(void.class, ServerLevel.class, LivingEntity.class, ItemInstance.class));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            plugin.getLogger().log(Level.WARNING, "Builder's Stick archaeology unavailable. Using vanilla loot.", failure);
            return null;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        var block = event.getBlockPlaced();
        if (!event.canBuild() || !suspicious(block.getType())) return;
        // Survival drops already have no table. Also exclude placed copies with block data.
        if (block.getState(false) instanceof BrushableBlock tile) {
            tile.getPersistentDataContainer().set(placed, PersistentDataType.BYTE, (byte) 1);
            tile.getPersistentDataContainer().remove(savedLoot);
            if (BuilderItem.matches(tile.getItem())) tile.setItem(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBrush(EntityChangeBlockEvent event) {
        if (unpack == null || !(event.getEntity() instanceof CraftPlayer player)) return;
        var block = (CraftBlock) event.getBlock();
        Material type = block.getType();
        if (!suspicious(type) || event.getTo() != type
                || !(event.getBlockData() instanceof Brushable dust) || dust.getDusted() != 1
                || !(block.getBlockData() instanceof Brushable old) || old.getDusted() != 0) return;

        ServerLevel level = block.getCraftWorld().getHandle();
        if (!(level.getBlockEntity(block.getPosition()) instanceof BrushableBlockEntity tile)
                || tile.lootTable == null || !tile.item.isEmpty()
                || tile.persistentDataContainer.has(placed)) return;

        var pool = ArchaeologyPool.find(type, tile.lootTable.identifier().toString());
        if (pool == null) return;
        LivingEntity actor = player.getHandle();
        var tool = actor.getUseItem();
        if (!tool.is(net.minecraft.world.item.Items.BRUSH)) return;
        double chance = stick.archaeologyChance();
        if (chance <= 0 || !ArchaeologyPool.wins(chance, ThreadLocalRandom.current().nextDouble(100))) return;
        try {
            var reward = NexoReward.build();
            if (reward == null) return;
            // On a failed gate vanilla unpacks after the event. Either path consumes the
            // table before a tip is shown. Resetting dust or saving/unloading cannot restore it.
            unpack.invokeExact(tile, level, actor, (ItemInstance) tool);
            if (tile.lootTable != null || tile.item.isEmpty()) return;
            var result = CraftItemStack.asBukkitCopy(tile.item);
            if (!pool.replaces(result.getType()) || result.getAmount() != 1
                    || !result.isSimilar(ItemStack.of(result.getType()))) {
                tile.persistentDataContainer.set(savedLoot, PersistentDataType.BYTE_ARRAY, result.serializeAsBytes());
            }
            tile.item = reward;
            tile.setChanged();
        } catch (Throwable failure) {
            if (failure instanceof Error error && !(error instanceof LinkageError)) throw error;
            plugin.getLogger().log(Level.WARNING, "Could not apply Builder's Stick loot at " + block.getLocation(), failure);
        }
    }

    // The vanilla animation has one slot. Release protected loot alongside the stick once
    // brushing finishes, honouring pending rewards even after a gameplay reload.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDrop(BlockDropItemEvent event) {
        if (!(event.getBlockState() instanceof BrushableBlock tile) || event.getItems().size() != 1) return;
        var drop = event.getItems().getFirst();
        if (!BuilderItem.matches(drop.getItemStack())) return;
        byte[] encoded = tile.getPersistentDataContainer().get(savedLoot, PersistentDataType.BYTE_ARRAY);
        if (encoded == null) return;
        ItemStack original = ItemStack.deserializeBytes(encoded);
        drop.getWorld().dropItem(drop.getLocation(), original);
    }

    private static boolean suspicious(Material type) {
        return type == Material.SUSPICIOUS_SAND || type == Material.SUSPICIOUS_GRAVEL;
    }

    private static final class NexoReward {
        static net.minecraft.world.item.ItemStack build() {
            var builder = com.nexomc.nexo.api.NexoItems.itemFromId(BuilderStickListener.ITEM_ID);
            if (builder == null) return null;
            var item = builder.build();
            return item.getType() == BuilderItem.MATERIAL && item.getAmount() == 1 && BuilderItem.matches(item)
                    ? CraftItemStack.asNMSCopy(item) : null;
        }
    }
}
