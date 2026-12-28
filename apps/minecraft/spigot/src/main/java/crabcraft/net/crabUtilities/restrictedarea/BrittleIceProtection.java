package crabcraft.net.crabUtilities.restrictedarea;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.data.Ageable;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockFadeEvent;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/** Handles the last step on already cracked ice, for which Paper omits EntityChangeBlockEvent. */
final class BrittleIceProtection {
    private Propagation pending;

    void clearPropagation() {
        pending = null;
    }

    boolean protects(BlockFadeEvent event, Predicate<Player> restricted) {
        var block = event.getBlock();
        var world = block.getWorld();
        var pos = new BlockPos(block.getX(), block.getY(), block.getZ());
        int tick = Bukkit.getCurrentTick();
        if (pending != null) {
            if (pending.consume(world.getUID(), tick, pos)) return true;
            pending = null;
        }
        if (event.getNewState().getType() != Material.AIR
                || !(block.getBlockData() instanceof Ageable ice)
                || ice.getAge() != ice.getMaximumAge()) return false;

        // Mobs step during entity ticks. Players normally step later, during
        // the connection tick. Match the exact supporting block used by stepOn
        // even when the player's centre is over the edge of another block.
        var ticking = ServerLevel.getCurrentlyTickingEntities();
        if (!ticking.isEmpty()) {
            if (!(ticking.getFirst() instanceof ServerPlayer player)
                    || !restricted.test(player.getBukkitEntity())) return false;
        } else {
            boolean restrictedStep = false;
            for (Player player : world.getNearbyPlayers(block.getLocation().add(0.5, 1, 0.5), 1.0)) {
                var handle = ((CraftPlayer) player).getHandle();
                if (!handle.onGround() || handle.isSpectator() || !pos.equals(handle.getOnPosLegacy())) continue;
                if (!restricted.test(player)) return false; // Another player can legitimately break it.
                restrictedStep = true;
            }
            if (!restrictedStep) return false;
        }

        // In 26.4.1 slightlyMelt still returns true after a cancelled final
        // fade. Paper immediately tries to crack each face neighbour once.
        pending = new Propagation(world.getUID(), tick, pos);
        return true;
    }

    static final class Propagation {
        private final UUID world;
        private final int tick;
        private final Set<BlockPos> neighbours = new HashSet<>();

        Propagation(UUID world, int tick, BlockPos origin) {
            this.world = world;
            this.tick = tick;
            for (Direction face : Direction.values()) neighbours.add(origin.relative(face));
        }

        boolean consume(UUID world, int tick, BlockPos pos) {
            return this.tick == tick && this.world.equals(world) && neighbours.remove(pos);
        }
    }
}
