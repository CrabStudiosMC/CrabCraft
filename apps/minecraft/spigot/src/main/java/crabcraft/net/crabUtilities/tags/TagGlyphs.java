package crabcraft.net.crabUtilities.tags;

import crabcraft.net.crabUtilities.CrabUtilities;
import net.kyori.adventure.text.Component;

/** Keeps the optional Nexo classes outside the service and placeholder class graph. */
@FunctionalInterface
interface TagGlyphs extends AutoCloseable {
    Component preview(String glyphId);

    @Override
    default void close() {}

    static TagGlyphs create(CrabUtilities plugin) {
        var nexo = plugin.getServer().getPluginManager().getPlugin("Nexo");
        if (nexo == null || !nexo.isEnabled()) return id -> null;
        try {
            return new NexoTagGlyphBridge(plugin);
        } catch (LinkageError exception) {
            plugin.getLogger().warning("Nexo tag glyphs are unavailable: " + exception.getMessage());
            return id -> null;
        }
    }
}
