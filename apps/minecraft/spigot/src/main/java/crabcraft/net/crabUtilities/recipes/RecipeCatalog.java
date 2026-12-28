package crabcraft.net.crabUtilities.recipes;

import org.bukkit.DyeColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.BlastingRecipe;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.inventory.StonecuttingRecipe;
import org.bukkit.inventory.recipe.CookingBookCategory;
import org.bukkit.inventory.recipe.CraftingBookCategory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Native recipes with component-exact inputs so custom items cannot be consumed. */
final class RecipeCatalog {
    private static final List<String> TREES = List.of("OAK", "SPRUCE", "BIRCH", "JUNGLE", "ACACIA",
            "DARK_OAK", "MANGROVE", "CHERRY", "PALE_OAK", "POPLAR");
    private static final List<String> FUNGI = List.of("CRIMSON", "WARPED");
    private final Map<NamespacedKey, Recipe> recipes = new LinkedHashMap<>();

    static Map<NamespacedKey, Recipe> enabled(ConfigurationSection config) {
        var catalog = new RecipeCatalog();
        if (config.getBoolean("tweaks.recipes.expanded-blasting", true)) catalog.blasting();
        if (config.getBoolean("tweaks.recipes.woodcutting", true)) {
            TREES.forEach(catalog::woodcutting);
            FUNGI.forEach(catalog::woodcutting);
            catalog.woodcutting("BAMBOO");
        }
        if (config.getBoolean("tweaks.recipes.log-stripping", true)) {
            for (String tree : TREES) {
                catalog.strip(tree + "_LOG");
                catalog.strip(tree + "_WOOD");
            }
            for (String fungus : FUNGI) {
                catalog.strip(fungus + "_STEM");
                catalog.strip(fungus + "_HYPHAE");
            }
            catalog.strip("BAMBOO_BLOCK");
        }
        if (config.getBoolean("tweaks.recipes.re-dye-glass", true)) {
            catalog.recolour("_STAINED_GLASS");
            catalog.recolour("_STAINED_GLASS_PANE");
        }
        return catalog.recipes;
    }

    private void blasting() {
        blast("COBBLESTONE", "STONE");
        blast("STONE", "SMOOTH_STONE");
        blast("COBBLED_DEEPSLATE", "DEEPSLATE");
        for (String block : List.of("STONE_BRICKS", "DEEPSLATE_BRICKS", "DEEPSLATE_TILES",
                "NETHER_BRICKS", "POLISHED_BLACKSTONE_BRICKS")) {
            blast(block, "CRACKED_" + block);
        }
        blast("NETHERRACK", "NETHER_BRICK");
        blast("BASALT", "SMOOTH_BASALT");
        blast("QUARTZ_BLOCK", "SMOOTH_QUARTZ");
        blast("SANDSTONE", "SMOOTH_SANDSTONE");
        blast("RED_SANDSTONE", "SMOOTH_RED_SANDSTONE");
        blast("SAND", "GLASS", "RED_SAND");
        blast("CLAY_BALL", "BRICK");
        blast("CLAY", "TERRACOTTA");
        for (DyeColor colour : DyeColor.values()) {
            blast(colour + "_TERRACOTTA", colour + "_GLAZED_TERRACOTTA");
        }
    }

    private void blast(String input, String output, String... alternatives) {
        Material source = Material.getMaterial(input);
        Material result = Material.getMaterial(output);
        if (source == null || result == null) return;
        var choices = new ArrayList<ItemStack>();
        choices.add(ItemStack.of(source));
        for (String alternative : alternatives) {
            Material material = Material.getMaterial(alternative);
            if (material != null) choices.add(ItemStack.of(material));
        }
        float xp = switch (source) {
            case CLAY_BALL -> 0.3f;
            case CLAY -> 0.35f;
            default -> 0.1f;
        };
        var key = key("blasting", result);
        // Both 26.3 and 26.4.1 apply the blast furnace's 2x multiplier via the fuel.
        var recipe = new BlastingRecipe(key, ItemStack.of(result), RecipeChoice.exactChoice(choices), xp, 200);
        recipe.setCategory(result.isBlock() ? CookingBookCategory.BLOCKS : CookingBookCategory.MISC);
        recipes.put(key, recipe);
    }

    private void woodcutting(String wood) {
        cut(wood + "_PLANKS", wood + "_STAIRS", 1);
        cut(wood + "_PLANKS", wood + "_SLAB", 2);
    }

    private void strip(String input) {
        cut(input, "STRIPPED_" + input, 1);
    }

    private void cut(String input, String output, int count) {
        Material source = Material.getMaterial(input);
        Material result = Material.getMaterial(output);
        if (source == null || result == null) return;
        var key = key("stonecutting", result);
        recipes.put(key, new StonecuttingRecipe(key, ItemStack.of(result, count),
                RecipeChoice.exactChoice(ItemStack.of(source))));
    }

    private void recolour(String suffix) {
        var glass = Arrays.stream(DyeColor.values())
                .map(colour -> Material.getMaterial(colour + suffix))
                .filter(Objects::nonNull).map(ItemStack::of).toList();
        if (glass.isEmpty()) return;
        var choice = RecipeChoice.exactChoice(glass);
        for (DyeColor colour : DyeColor.values()) {
            Material result = Material.getMaterial(colour + suffix);
            Material dye = Material.getMaterial(colour + "_DYE");
            if (result == null || dye == null) continue;
            var key = key("redye", result);
            var recipe = new ShapelessRecipe(key, ItemStack.of(result, 8));
            recipe.setCategory(CraftingBookCategory.BUILDING);
            for (int slot = 0; slot < 8; slot++) recipe.addIngredient(choice);
            recipe.addIngredient(RecipeChoice.exactChoice(ItemStack.of(dye)));
            recipes.put(key, recipe);
        }
    }

    private static NamespacedKey key(String station, Material result) {
        return new NamespacedKey("crabutilities", station + "/" + result.name().toLowerCase(Locale.ROOT));
    }
}
