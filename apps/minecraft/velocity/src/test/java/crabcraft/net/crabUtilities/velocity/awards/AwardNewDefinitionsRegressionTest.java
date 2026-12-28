package crabcraft.net.crabUtilities.velocity.awards;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

final class AwardNewDefinitionsRegressionTest {

    public static void main(String[] args) throws Exception {
        Map<String, JsonObject> rows = loadSeedRows();
        checkTitle(rows, "collect_potato", "Absolute Spud");
        checkTitle(rows, "craft_bricks", "Bricklayer");
        checkTitle(rows, "craft_honey_block", "Honey I'm Home");
        checkTitle(rows, "craft_redstone_components", "Redstone Crafter");
        checkTitle(rows, "mine_ground", "Excavator");
        checkTitle(rows, "mine_lectern", "Librarian Reroller");
        checkTitle(rows, "xp_level", "Level Headed");
        check(rows.get("xp_level").getAsJsonObject("reader").get("type").getAsString()
                        .equals("custom-int"),
                "Level Headed does not use the custom reader");

        Map<String, AwardDefinition> definitions = new HashMap<>();
        for (JsonObject row : rows.values()) {
            AwardDefinition definition = definitionFrom(row);
            definitions.put(definition.id, definition);
        }

        JsonObject stats = JsonParser.parseString("""
                {"stats":{
                  "minecraft:picked_up":{"minecraft:potato":23},
                  "minecraft:crafted":{
                    "minecraft:bricks":37,
                    "minecraft:brick":41,
                    "minecraft:honey_block":7,
                    "minecraft:comparator":3,
                    "minecraft:repeater":5,
                    "minecraft:observer":2,
                    "minecraft:crafting_table":99
                  },
                  "minecraft:mined":{
                    "minecraft:clay":29,
                    "minecraft:lectern":11
                  },
                  "minecraft:used":{
                    "minecraft:egg":13,
                    "minecraft:brown_egg":17,
                    "minecraft:blue_egg":19,
                    "minecraft:snowball":97
                  }
                }}
                """).getAsJsonObject();
        JsonObject customMetrics = new JsonObject();
        customMetrics.addProperty("xp_level", 42);

        AwardEvaluator evaluator = new AwardEvaluator(definitions);
        checkDeepFreezeDefinitions(evaluator);
        Map<String, Double> scores = evaluator.evaluate(stats, customMetrics);

        check(scores.get("collect_potato") == 23d, "Absolute Spud read the wrong score");
        check(scores.get("craft_bricks") == 37d,
                "Bricklayer did not count only crafted brick blocks");
        check(scores.get("craft_honey_block") == 7d, "Honey I'm Home read the wrong score");
        check(scores.get("craft_redstone_components") == 10d,
                "Redstone Crafter did not sum only redstone components");
        check(scores.get("mine_ground") == 29d,
                "Excavator did not count mined clay");
        check(scores.get("mine_lectern") == 11d, "Librarian Reroller read the wrong score");
        check(scores.get("use_egg") == 49d,
                "Egg Tosser did not sum normal, brown, and blue eggs");
        check(scores.get("xp_level") == 42d,
                "Level Headed did not read the custom XP level");

        JsonObject zeroMetrics = new JsonObject();
        zeroMetrics.addProperty("xp_level", 0);
        Map<String, Double> zeroScores = evaluator.evaluate(stats, zeroMetrics);
        check(zeroScores.containsKey("xp_level") && zeroScores.get("xp_level") == 0d,
                "an explicit zero XP level was treated as missing");

        Map<String, Double> missingScores = evaluator.evaluate(stats, new JsonObject());
        check(!missingScores.containsKey("xp_level"),
                "a missing XP level would overwrite the last valid score");
        check(missingScores.get("collect_potato") == 23d,
                "missing custom metrics suppressed vanilla award scores");

        JsonObject invalidMetrics = new JsonObject();
        invalidMetrics.addProperty("xp_level", "42");
        check(!evaluator.evaluate(stats, invalidMetrics).containsKey("xp_level"),
                "a non-numeric XP level was accepted");
    }

    private static void checkDeepFreezeDefinitions(AwardEvaluator evaluator) {
        JsonObject stats = JsonParser.parseString("""
                {"stats":{
                  "minecraft:killed":{
                    "minecraft:zombie":1, "minecraft:zombie_villager":2, "minecraft:husk":3,
                    "minecraft:drowned":4, "minecraft:frostbite":5, "minecraft:stray":50
                  },
                  "minecraft:mined":{
                    "minecraft:ice":1, "minecraft:blue_ice":2, "minecraft:packed_ice":3,
                    "minecraft:frosted_ice":4, "minecraft:brittle_ice":5,
                    "minecraft:chiseled_packed_ice":6, "minecraft:packed_ice_bricks":7,
                    "minecraft:packed_ice_brick_slab":30, "minecraft:icicle":40,
                    "minecraft:ice_crystal":50
                  },
                  "minecraft:used":{
                    "minecraft:stone_bricks":1, "minecraft:packed_ice_bricks":2,
                    "minecraft:polished_calcite_bricks":3, "minecraft:snow_bricks":4,
                    "minecraft:packed_ice_brick_slab":11, "minecraft:calcite_stairs":12,
                    "minecraft:snow_brick_wall":13, "minecraft:snowball":14,
                    "minecraft:ice_ball":15
                  }
                }}
                """).getAsJsonObject();
        Map<String, Double> scores = evaluator.evaluate(stats);
        check(scores.get("kill_zombie") == 15d,
                "Undead Purger must count Frostbites alongside the existing zombie variants");
        check(scores.get("mine_ice") == 28d,
                "Ice Breaker must count the seven blocks in the 26.4.1 ice tag");
        check(scores.get("place_masonry") == 10d,
                "Master Mason must count full brick blocks separately from slabs, stairs and walls");
        check(scores.get("place_slabs") == 11d && scores.get("place_stairs") == 12d
                        && scores.get("place_wall") == 13d,
                "the new slab, stair and wall variants must count towards their own awards");
        check(scores.get("use_snowball") == 14d, "Ice Balls counted as Snowballs");
    }

    private static Map<String, JsonObject> loadSeedRows() throws Exception {
        Map<String, JsonObject> rowsById = new HashMap<>();
        try (var input = AwardNewDefinitionsRegressionTest.class
                .getResourceAsStream("/crabcraft/awards.json")) {
            check(input != null, "bundled awards seed is missing");
            JsonArray rows = JsonParser.parseReader(
                    new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonArray();
            for (var element : rows) {
                JsonObject row = element.getAsJsonObject();
                String id = row.get("id").getAsString();
                rowsById.put(id, row);
            }
        }
        return rowsById;
    }

    private static AwardDefinition definitionFrom(JsonObject row) {
        JsonObject reader = row.getAsJsonObject("reader");
        AwardDefinition definition = new AwardDefinition();
        definition.id = row.get("id").getAsString();
        definition.reader = new AwardDefinition.Reader();
        definition.reader.type = reader.get("type").getAsString();
        definition.reader.path = reader.getAsJsonArray("path").asList().stream()
                .map(element -> element.getAsString())
                .toList();
        if (reader.has("patterns")) {
            definition.reader.patterns = reader.getAsJsonArray("patterns").asList().stream()
                    .map(element -> element.getAsString())
                    .toList();
        }
        return definition;
    }

    private static void checkTitle(Map<String, JsonObject> rows, String id, String title) {
        check(rows.containsKey(id), id + " is missing from the award seed");
        check(rows.get(id).get("title").getAsString().equals(title),
                id + " has an unexpected title");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
