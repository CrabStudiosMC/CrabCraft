package crabcraft.net.crabUtilities.bingo;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.Function;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** Moving or destroying a block invalidates the placement at both ends of the move. */
public abstract class BlockBingoDetector extends BingoDetector.Timed {
    BlockBingoDetector(JavaPlugin plugin, BiPredicate<Player, BingoTask> tracking, BiConsumer<Player, BingoTask> completion) {
        super(plugin, tracking, completion);
    }

    abstract void removeTrackedBlock(BlockKey key);

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public final void onBlockExplosion(BlockExplodeEvent event) {
        event.blockList().forEach(block -> removeTrackedBlock(BlockKey.from(block)));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public final void onEntityExplosion(EntityExplodeEvent event) {
        event.blockList().forEach(block -> removeTrackedBlock(BlockKey.from(block)));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public final void onPistonExtend(BlockPistonExtendEvent event) {
        removePistonBlocks(event.getBlocks(), event.getDirection());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public final void onPistonRetract(BlockPistonRetractEvent event) {
        removePistonBlocks(event.getBlocks(), event.getDirection());
    }

    private void removePistonBlocks(List<Block> blocks, BlockFace direction) {
        for (Block block : blocks) {
            BlockKey key = BlockKey.from(block);
            removeTrackedBlock(key);
            removeTrackedBlock(key.relative(direction));
        }
    }

    static boolean sameWorld(Location first, Location second) {
        return first.getWorld() != null && first.getWorld().equals(second.getWorld());
    }

    static ItemStack singleItem(ItemStack stack) {
        ItemStack copy = stack.clone();
        copy.setAmount(1);
        return copy;
    }

    record TimedPlayer(UUID playerId, int tick) {}
    record ProjectileShot(UUID playerId, Location origin, int tick) {}

    /** Per-player FIFO eviction, with a reverse index so resetting one player never scans all blocks. */
    static final class OwnedBlocks<T> {
        private final Map<BlockKey, T> blocks = new HashMap<>();
        private final Map<UUID, LinkedHashSet<BlockKey>> byOwner = new HashMap<>();
        private final int limit;
        private final Function<T, UUID> owner;

        OwnedBlocks(int limit, Function<T, UUID> owner) {
            this.limit = limit;
            this.owner = owner;
        }

        static OwnedBlocks<UUID> players(int limit) {
            return new OwnedBlocks<>(limit, Function.identity());
        }

        T get(BlockKey key) { return blocks.get(key); }

        void put(BlockKey key, T value) {
            UUID id = owner.apply(value);
            T previous = blocks.put(key, value);
            if (previous != null) {
                UUID old = owner.apply(previous);
                if (old.equals(id)) return;
                unlink(old, key);
            }
            var keys = byOwner.computeIfAbsent(id, ignored -> new LinkedHashSet<>());
            keys.add(key);
            if (keys.size() > limit) blocks.remove(keys.removeFirst());
        }

        T remove(BlockKey key) {
            T value = blocks.remove(key);
            if (value != null) unlink(owner.apply(value), key);
            return value;
        }

        private void unlink(UUID id, BlockKey key) {
            var keys = byOwner.get(id);
            keys.remove(key);
            if (keys.isEmpty()) byOwner.remove(id);
        }

        Set<BlockKey> reset(UUID id) {
            var keys = byOwner.remove(id);
            if (keys == null) return Set.of();
            keys.forEach(blocks::remove);
            return keys;
        }

        void clear() {
            blocks.clear();
            byOwner.clear();
        }
    }
}
