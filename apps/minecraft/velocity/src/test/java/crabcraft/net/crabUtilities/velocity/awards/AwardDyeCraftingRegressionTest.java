package crabcraft.net.crabUtilities.velocity.awards;

import com.google.gson.JsonParser;

import java.util.List;
import java.util.Map;

final class AwardDyeCraftingRegressionTest {

    public static void main(String[] args) {
        AwardDefinition definition = new AwardDefinition();
        definition.id = "craft_dye";
        definition.reader = new AwardDefinition.Reader();
        definition.reader.type = "match-sum";
        definition.reader.path = List.of("minecraft:crafted");
        // Duplicates and overlapping literal/regex matches must still count each key once.
        definition.reader.patterns = List.of("minecraft:red_dye", "minecraft:red_dye",
                "minecraft:.+_dye", "minecraft:blue_.+", "minecraft:yellow_dust");

        var evaluator = new AwardEvaluator(Map.of(definition.id, definition));
        var stats = JsonParser.parseString("""
                {"stats":{"minecraft:crafted":{
                  "minecraft:red_dye":16,
                  "minecraft:blue_dye":24,
                  "minecraft:white_dye":8,
                  "minecraft:green_dye":"8",
                  "minecraft:red_dye_extra":100,
                  "minecraft:red_wool":64,
                  "example:red_dye":100
                }}}
                """).getAsJsonObject();
        check(evaluator.evaluate(stats).get(definition.id) == 48d, "dyes were not summed exactly once");
        var another = JsonParser.parseString("""
                {"minecraft:crafted":{"minecraft:yellow_dust":9,"minecraft:purple_dye":5}}
                """).getAsJsonObject();
        check(evaluator.evaluate(another).get(definition.id) == 14d, "matcher state leaked across players");
        check(evaluator.evaluate(null).get(definition.id) == 0d, "missing stats should score zero");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
