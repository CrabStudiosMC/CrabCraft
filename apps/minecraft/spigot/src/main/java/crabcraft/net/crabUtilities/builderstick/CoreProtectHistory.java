package crabcraft.net.crabUtilities.builderstick;

import net.coreprotect.CoreProtect;
import net.coreprotect.CoreProtectAPI;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.plugin.Plugin;

/** Kept separate so servers without CoreProtect can still load CrabUtilities. */
final class CoreProtectHistory implements BuilderHistory {
    private final CoreProtect plugin;
    private final CoreProtectAPI api;

    CoreProtectHistory(Plugin plugin) {
        this.plugin = (CoreProtect) plugin;
        this.api = this.plugin.getAPI();
    }

    @Override
    public boolean ready() {
        return plugin.isEnabled() && api.isEnabled();
    }

    @Override
    public boolean record(String actor, Block block, BlockData before, BlockData after) {
        // CoreProtect replays a replacement as a removal followed by a placement.
        // Log the complete data both times even though the material hasn't changed.
        var location = block.getLocation();
        return api.logRemoval(actor, location, before.getMaterial(), before)
                && api.logPlacement(actor, location, after.getMaterial(), after);
    }
}
