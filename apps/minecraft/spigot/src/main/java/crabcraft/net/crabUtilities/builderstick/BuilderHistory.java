package crabcraft.net.crabUtilities.builderstick;

import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;

/** Implementations are called synchronously on the server thread. */
interface BuilderHistory {
    boolean ready();

    boolean record(String actor, Block block, BlockData before, BlockData after);

    default boolean apply(String actor, Block block, BlockData before, BlockData after) {
        if (!ready() || before.equals(after) || !before.equals(block.getBlockData())) return false;
        // Notify clients without asking neighbouring blocks to recompute custom geometry.
        block.setBlockData(after, false);
        boolean logged = false;
        try {
            if (after.equals(block.getBlockData())) {
                logged = record(actor, block, before, after);
            }
            return logged;
        } finally {
            if (!logged) block.setBlockData(before, false);
        }
    }
}
