package crabcraft.net.crabUtilities.velocity.db;

import com.google.gson.JsonParser;
import java.util.List;

public final class StatsParserRegressionTest {
    public static void main(String[] args) {
        var root = JsonParser.parseString("""
            {"DataVersion":5141,"stats":{"minecraft:used":{
              "minecraft:ice_ball":17,"minecraft:snowball":3,"minecraft:iron_pickaxe":4,
              "minecraft:music_disc_flurry":2,"minecraft:frostbite_spawn_egg":1,
              "minecraft:ice_crystal":2,"minecraft:oak_log":3,"minecraft:packed_ice_bricks":1,
              "minecraft:polished_calcite_brick_stairs":5,"minecraft:snow_bricks":2
            }}}
            """).getAsJsonObject();
        for (var input : List.of(root, root.getAsJsonObject("stats"))) {
            var stats = StatsParser.parse(input);
            if (stats.totalBlocksPlaced != 13) throw new AssertionError("counted " + stats.totalBlocksPlaced + " placements");
            var top = JsonParser.parseString(stats.topItemUsed).getAsJsonObject();
            if (!"minecraft:ice_ball".equals(top.get("id").getAsString()) || top.get("count").getAsInt() != 17) {
                throw new AssertionError("item-use statistics must still include projectiles");
            }
        }
    }
}
