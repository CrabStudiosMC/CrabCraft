package crabcraft.net.crabUtilities.builderstick;

import org.bukkit.Material;

import java.util.List;

import static org.bukkit.Material.*;

final class BuilderArchaeologyRegressionTest {
    public static void main(String[] args) {
        check(ArchaeologyPool.values().length == 6);
        for (var pool : ArchaeologyPool.values()) {
            check(ArchaeologyPool.find(pool.block, pool.table) == pool);
            Material wrong = pool.block == SUSPICIOUS_SAND ? SUSPICIOUS_GRAVEL : SUSPICIOUS_SAND;
            check(ArchaeologyPool.find(wrong, pool.table) == null);
            check(ArchaeologyPool.find(pool.block, pool.table.replace("minecraft:", "other:")) == null);
            check(ArchaeologyPool.find(pool.block, null) == null);
            check(!pool.replaces(SNIFFER_EGG) && !pool.replaces(DIAMOND));
            check(!pool.replaces(MUSIC_DISC_RELIC) && !pool.replaces(BLADE_POTTERY_SHERD));
            check(!pool.replaces(HOST_ARMOR_TRIM_SMITHING_TEMPLATE));
        }
        check(ArchaeologyPool.TRAIL.replaces(BRICK));
        check(!ArchaeologyPool.RARE.replaces(BRICK));
        check(ArchaeologyPool.WELL.replaces(STICK));
        check(ArchaeologyPool.PYRAMID.replaces(GUNPOWDER));
        check(ArchaeologyPool.COLD.replaces(COAL) && ArchaeologyPool.WARM.replaces(WHEAT));

        for (Object bad : List.of(-1, 100.01, "2%", true, Double.NaN, Double.POSITIVE_INFINITY)) {
            check(!ArchaeologyPool.validChance(bad));
        }
        for (double percent : new double[]{0, 0.5, 2, 37.5, 99.99, 100}) {
            check(ArchaeologyPool.validChance(percent));
            int hits = 0;
            for (int i = 0; i < 10000; i++) {
                if (ArchaeologyPool.wins(percent, i / 100.0)) hits++;
            }
            check(hits == Math.round(percent * 100));
        }
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Unexpected archaeology policy");
    }
}
