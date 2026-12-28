package crabcraft.net.crabUtilities.recipes;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeMap;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import org.bukkit.DyeColor;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.craftbukkit.inventory.CraftRecipe;
import org.bukkit.craftbukkit.util.CraftNamespacedKey;
import org.bukkit.inventory.BlastingRecipe;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.inventory.StonecuttingRecipe;

import java.io.InputStreamReader;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Logger;

final class CustomRecipesRegressionTest {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var registries = VanillaRegistries.createWorldLookup();
        BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(registries).forEach(components -> components.apply());

        var config = new YamlConfiguration();
        config.load(reader("/modules/tweaks.yml"));
        var all = RecipeCatalog.enabled(config);
        check(all.size() == 115, "expected 115 recipes, got " + all.size());
        check(RecipeCatalog.enabled(new YamlConfiguration()).keySet().equals(all.keySet()), "missing defaults");
        var blasts = new HashSet<>(List.of("stone", "smooth_stone", "cracked_stone_bricks", "deepslate",
                "cracked_deepslate_bricks", "cracked_deepslate_tiles", "nether_brick", "cracked_nether_bricks",
                "cracked_polished_blackstone_bricks", "smooth_basalt", "smooth_quartz", "glass", "smooth_sandstone",
                "smooth_red_sandstone", "brick", "terracotta"));
        for (DyeColor dye : DyeColor.values()) blasts.add(dye.name().toLowerCase(Locale.ROOT) + "_glazed_terracotta");
        var remaining = new HashSet<>(all.keySet());
        for (var entry : all.entrySet()) {
            var key = entry.getKey();
            check(key.getNamespace().equals("crabutilities") && ((Keyed) entry.getValue()).getKey().equals(key),
                    "wrong registration key " + key);
            if (entry.getValue() instanceof BlastingRecipe recipe) {
                check(blasts.remove(recipe.getResult().getType().name().toLowerCase(Locale.ROOT)), "unlisted blast " + key);
                verifyBlast(recipe);
                remaining.remove(key);
            }
        }
        check(blasts.isEmpty() && remaining.size() == 83, "expected 32 blast conversions");
        for (String wood : List.of("oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "mangrove",
                "cherry", "pale_oak", "poplar", "bamboo", "crimson", "warped")) {
            verifyCut(all, remaining, wood + "_planks", wood + "_stairs", 1);
            verifyCut(all, remaining, wood + "_planks", wood + "_slab", 2);
            check(vanilla(wood + "_stairs").getAsJsonObject("result").get("count").getAsInt() == 4,
                    "vanilla stairs must still yield four");
            List<String> parts = switch (wood) {
                case "bamboo" -> List.of("block");
                case "crimson", "warped" -> List.of("stem", "hyphae");
                default -> List.of("log", "wood");
            };
            for (String part : parts) {
                String input = wood + "_" + part;
                verifyCut(all, remaining, input, "stripped_" + input, 1);
            }
        }
        for (DyeColor dye : DyeColor.values()) {
            for (String suffix : List.of("_stained_glass", "_stained_glass_pane")) {
                String colour = dye.name().toLowerCase(Locale.ROOT);
                var key = key("redye/" + colour + suffix);
                check(remaining.remove(key), "missing " + key);
                verifyGlass((ShapelessRecipe) all.get(key), colour, suffix);
            }
        }
        check(remaining.isEmpty(), "unexpected recipes " + remaining);
        verifyLifecycle(config, all);
    }

    private static void verifyBlast(BlastingRecipe recipe) {
        String output = recipe.getResult().getType().name().toLowerCase(Locale.ROOT);
        var vanilla = vanilla(output);
        check(recipe.getKey().equals(key("blasting/" + output)) && recipe.getResult().getAmount() == 1,
                "incorrect blast output " + output);
        check(vanilla.get("type").getAsString().equals("minecraft:smelting")
                && vanilla.getAsJsonObject("result").get("id").getAsString().equals("minecraft:" + output)
                && vanilla.get("experience").getAsFloat() == recipe.getExperience(), "vanilla XP mismatch " + output);
        check(recipe.getCookingTime() == 200 && vanilla.get("cookingtime").getAsInt() == recipe.getCookingTime()
                && vanilla("iron_ingot_from_blasting_iron_ore").get("cookingtime").getAsInt() == recipe.getCookingTime(),
                "fuel already doubles speed " + output);
        var inputs = output.equals("glass") ? Set.of("sand", "red_sand")
                : Set.of(vanilla.get("ingredient").getAsString().substring("minecraft:".length()));
        check(choiceNames(recipe.getInputChoice()).equals(inputs), "wrong blast inputs " + output);
        var nativeRecipe = (net.minecraft.world.item.crafting.BlastingRecipe)
                CraftRecipe.fromBukkitRecipe(recipe).toMinecraftRecipe().value();
        for (String input : inputs) {
            var item = stack(input);
            check(nativeRecipe.matches(new SingleRecipeInput(item), null), "blast missed " + input);
            markCustom(item);
            check(!nativeRecipe.matches(new SingleRecipeInput(item), null), "custom blast input " + input);
        }
    }

    private static void verifyCut(Map<NamespacedKey, Recipe> recipes, Set<NamespacedKey> remaining,
                                  String input, String output, int amount) {
        var key = key("stonecutting/" + output);
        check(remaining.remove(key), "missing " + key);
        var cut = (StonecuttingRecipe) recipes.get(key);
        check(choiceNames(cut.getInputChoice()).equals(Set.of(input)), "wrong cut input " + key);
        check(cut.getResult().equals(ItemStack.of(material(output), amount)), "wrong cut yield " + key);
        var nativeRecipe = (net.minecraft.world.item.crafting.StonecutterRecipe)
                CraftRecipe.fromBukkitRecipe(cut).toMinecraftRecipe().value();
        var item = stack(input);
        check(nativeRecipe.matches(new SingleRecipeInput(item), null), "cut missed " + input);
        markCustom(item);
        check(!nativeRecipe.matches(new SingleRecipeInput(item), null), "custom cut input " + input);
    }

    private static void verifyGlass(ShapelessRecipe recipe, String colour, String suffix) {
        check(recipe.getResult().equals(ItemStack.of(material(colour + suffix), 8)), "wrong glass output");
        var choices = recipe.getChoiceList();
        var allowed = new HashSet<String>();
        for (DyeColor glass : DyeColor.values()) allowed.add(glass.name().toLowerCase(Locale.ROOT) + suffix);
        check(choices.size() == 9 && choices.stream().filter(c -> choiceNames(c).equals(allowed)).count() == 8
                && choices.stream().anyMatch(c -> choiceNames(c).equals(Set.of(colour + "_dye"))),
                "wrong glass ingredients " + recipe.getKey());
        var matcher = (net.minecraft.world.item.crafting.ShapelessRecipe)
                CraftRecipe.fromBukkitRecipe(recipe).toMinecraftRecipe().value();
        var grid = new ArrayList<net.minecraft.world.item.ItemStack>();
        for (String c : List.of("red", "blue", "yellow", "red", "blue", "yellow", "red", "blue")) {
            grid.add(stack(c + suffix));
        }
        grid.add(2, stack(colour + "_dye"));
        check(matcher.matches(CraftingInput.of(3, 3, grid), null), "mixed colours failed " + recipe.getKey());
        Collections.rotate(grid, 2);
        check(matcher.matches(CraftingInput.of(3, 3, grid), null), "recipe was not shapeless");
        for (String wrong : List.of("glass", "glass_pane", "tinted_glass", "air", "blue_dye",
                suffix.endsWith("pane") ? "red_stained_glass" : "red_stained_glass_pane")) {
            grid.set(0, wrong.equals("air") ? net.minecraft.world.item.ItemStack.EMPTY : stack(wrong));
            check(!matcher.matches(CraftingInput.of(3, 3, grid), null), "accepted " + wrong);
        }
        grid.set(0, stack("blue" + suffix));
        markCustom(grid.getFirst());
        check(!matcher.matches(CraftingInput.of(3, 3, grid), null), "accepted custom glass");
        grid.set(0, stack("blue" + suffix));
        markCustom(grid.get(4));
        check(!matcher.matches(CraftingInput.of(3, 3, grid), null), "accepted custom dye");
    }

    private static void verifyLifecycle(YamlConfiguration config, Map<NamespacedKey, Recipe> all) {
        var registry = RecipeMap.createEmpty();
        int[] batches = new int[2];
        var server = (Server) Proxy.newProxyInstance(Server.class.getClassLoader(), new Class<?>[]{Server.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getOnlinePlayers" -> List.of();
                    case "getLogger" -> Logger.getAnonymousLogger();
                    case "hasRecipe" -> registry.byKey(CraftNamespacedKey.toResourceKey(
                            Registries.RECIPE, (NamespacedKey) args[0])) != null;
                    case "addRecipes" -> {
                        batches[0]++;
                        for (Object value : (Iterable<?>) args[0]) {
                            registry.addRecipe(CraftRecipe.fromBukkitRecipe((Recipe) value).toMinecraftRecipe());
                        }
                        yield true;
                    }
                    case "removeRecipes" -> {
                        batches[1]++;
                        for (Object value : (Iterable<?>) args[0]) {
                            check(registry.removeRecipe(CraftNamespacedKey.toResourceKey(
                                    Registries.RECIPE, (NamespacedKey) value)), "removed missing key");
                        }
                        yield true;
                    }
                    default -> throw new AssertionError(method.getName());
                });
        var manager = new CustomRecipes();
        check(manager.sync(server, registry, all).equals(all.keySet()), "initial registration");
        manager.sync(server, registry, RecipeCatalog.enabled(config));
        check(batches[0] == 1 && batches[1] == 0, "duplicate registration");
        Map.of("expanded-blasting", 32, "woodcutting", 26, "log-stripping", 25, "re-dye-glass", 32)
                .forEach((feature, count) -> {
                    String path = "tweaks.recipes." + feature;
                    check(config.getBoolean(path), "feature not enabled by default " + path);
                    config.set(path, false);
                    var active = manager.sync(server, registry, RecipeCatalog.enabled(config));
                    check(active.size() == 115 - count && registry.values().size() == active.size(),
                            "failed to disable " + path);
                    config.set(path, true);
                    check(manager.sync(server, registry, RecipeCatalog.enabled(config)).equals(all.keySet()),
                            "failed to restore " + path);
                });
        var collision = CraftRecipe.fromBukkitRecipe(all.get(key("stonecutting/oak_stairs"))).toMinecraftRecipe();
        registry.removeRecipe(collision.id());
        registry.addRecipe(collision);
        var replacement = registry.byKey(collision.id());
        manager.sync(server, registry, Map.of());
        check(registry.values().size() == 1 && registry.byKey(collision.id()) == replacement, "removed a replacement");
        check(manager.sync(server, registry, all).size() == 114 && registry.byKey(collision.id()) == replacement,
                "overwrote an occupied key");
        manager.sync(server, registry, Map.of());
        check(registry.values().size() == 1, "shutdown leaked recipes");
    }

    private static void markCustom(net.minecraft.world.item.ItemStack item) {
        var tag = new net.minecraft.nbt.CompoundTag();
        tag.putString("nexo:id", "example");
        item.set(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(tag));
    }

    private static net.minecraft.world.item.ItemStack stack(String name) {
        return CraftItemStack.asNMSCopy(ItemStack.of(material(name)));
    }

    private static Material material(String name) {
        return Material.valueOf(name.toUpperCase(Locale.ROOT));
    }

    private static NamespacedKey key(String path) {
        return new NamespacedKey("crabutilities", path);
    }

    private static Set<String> choiceNames(RecipeChoice choice) {
        var names = new HashSet<String>();
        for (var item : ((RecipeChoice.ExactChoice) choice).getChoices()) {
            names.add(item.getType().name().toLowerCase(Locale.ROOT));
        }
        return names;
    }

    private static JsonObject vanilla(String name) {
        try (var in = reader("/data/minecraft/recipe/" + name + ".json")) {
            return JsonParser.parseReader(in).getAsJsonObject();
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }

    private static InputStreamReader reader(String path) {
        return new InputStreamReader(Objects.requireNonNull(CustomRecipesRegressionTest.class.getResourceAsStream(path),
                path), StandardCharsets.UTF_8);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
