package crabcraft.net.crabUtilities.builderstick;

import org.bukkit.Material;

import java.util.Set;

import static org.bukkit.Material.*;

/** A single independent roll per natural block. Only ordinary supplies can be replaced. */
enum ArchaeologyPool {
    TRAIL("trail_ruins_common", SUSPICIOUS_GRAVEL, WHEAT, WOODEN_HOE, BRICK),
    RARE("trail_ruins_rare", SUSPICIOUS_GRAVEL),
    COLD("ocean_ruin_cold", SUSPICIOUS_GRAVEL, WHEAT, WOODEN_HOE, COAL),
    WARM("ocean_ruin_warm", SUSPICIOUS_SAND, WHEAT, WOODEN_HOE, COAL),
    PYRAMID("desert_pyramid", SUSPICIOUS_SAND, GUNPOWDER),
    WELL("desert_well", SUSPICIOUS_SAND, STICK);

    final String table;
    final Material block;
    private final Set<Material> replaceable;

    ArchaeologyPool(String table, Material block, Material... replaceable) {
        this.table = "minecraft:archaeology/" + table;
        this.block = block;
        this.replaceable = Set.of(replaceable);
    }

    static ArchaeologyPool find(Material type, String key) {
        for (var pool : values()) {
            if (type == pool.block && pool.table.equals(key)) return pool;
        }
        return null;
    }

    static boolean validChance(Object value) {
        return value instanceof Number n && n.doubleValue() >= 0 && n.doubleValue() <= 100;
    }

    static boolean wins(double percent, double roll) {
        return roll >= 0 && roll < percent && percent <= 100;
    }

    boolean replaces(Material result) {
        return replaceable.contains(result);
    }
}
