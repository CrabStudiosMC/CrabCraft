package crabcraft.net.crabUtilities.builderstick;

import org.bukkit.Axis;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.Orientable;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.block.data.type.Chain;
import org.bukkit.block.data.type.Fence;
import org.bukkit.block.data.type.GlassPane;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.Wall;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class BuilderPropertiesRegressionTest {
    public static void main(String[] args) {
        stairsPreserveOtherProperties();
        slabsNeverChangeQuantity();
        sidesAreIndependent();
        onlyDecorativeAxesAndDirections();
        unsupportedPropertiesAreRejected();
    }

    private static void stairsPreserveOtherProperties() {
        BlockData stairs = data(Stairs.class, Material.OAK_STAIRS);
        keys(stairs, "facing", "half", "shape");
        cycle(stairs, "facing", "north", "east", "south", "west");
        cycle(stairs, "half", "bottom", "top");
        cycle(stairs, "shape", "straight", "inner left", "inner right", "outer left", "outer right");
        BlockData corner = BuilderProperties.cycle(stairs, "shape", true);
        BlockData rotated = BuilderProperties.cycle(corner, "facing", false);
        check("outer right".equals(BuilderProperties.value(rotated, "shape")), "lost corner on rotation");
        check("bottom".equals(BuilderProperties.value(rotated, "half")), "lost half on rotation");
    }

    private static void slabsNeverChangeQuantity() {
        BlockData slab = data(Slab.class, Material.STONE_SLAB);
        keys(slab, "type");
        cycle(slab, "type", "bottom", "top");
        ((Slab) slab).setType(Slab.Type.DOUBLE);
        keys(slab);
        denied(slab, "type");
    }

    private static void sidesAreIndependent() {
        for (BlockData block : List.of(data(Fence.class, Material.OAK_FENCE),
                data(Fence.class, Material.IRON_BARS), data(Fence.class, Material.COPPER_BARS),
                data(GlassPane.class, Material.BLUE_STAINED_GLASS_PANE))) {
            keys(block, "north", "east", "south", "west");
            for (String side : BuilderProperties.available(block)) {
                cycle(block, side, "false", "true");
            }
            BlockData corner = BuilderProperties.cycle(BuilderProperties.cycle(block, "east", false), "north", false);
            check("true".equals(BuilderProperties.value(corner, "east")), "editing north disconnected east");
            check("false".equals(BuilderProperties.value(corner, "west")), "editing north connected west");
            denied(block, "up");
        }
        BlockData wall = data(Wall.class, Material.BRICK_WALL);
        keys(wall, "north", "east", "south", "west", "up");
        for (String side : List.of("north", "east", "south", "west")) {
            cycle(wall, side, "none", "low", "tall");
        }
        cycle(wall, "up", "true", "false");
        BlockData connected = BuilderProperties.cycle(BuilderProperties.cycle(wall, "north", true), "south", false);
        BlockData postless = BuilderProperties.cycle(connected, "up", false);
        check("tall".equals(BuilderProperties.value(postless, "north")), "lost tall side");
        check("low".equals(BuilderProperties.value(postless, "south")), "lost low side");
    }

    private static void onlyDecorativeAxesAndDirections() {
        for (Material material : List.of(Material.OAK_LOG, Material.STRIPPED_WARPED_HYPHAE,
                Material.QUARTZ_PILLAR, Material.STRIPPED_BAMBOO_BLOCK, Material.BONE_BLOCK,
                Material.DEEPSLATE, Material.PEARLESCENT_FROGLIGHT)) {
            cycle(data(Orientable.class, material), "axis", "x", "y", "z");
        }
        cycle(data(Chain.class, Material.IRON_CHAIN), "axis", "x", "y", "z");
        for (Material material : List.of(Material.CARVED_PUMPKIN, Material.JACK_O_LANTERN,
                Material.YELLOW_GLAZED_TERRACOTTA)) {
            cycle(data(Directional.class, material), "facing", "north", "east", "south", "west");
        }
    }

    private static void unsupportedPropertiesAreRejected() {
        denied(data(Orientable.class, Material.NETHER_PORTAL), "axis");
        denied(data(Orientable.class, Material.CREAKING_HEART), "axis");
        denied(data(Directional.class, Material.HOPPER), "facing");
        denied(data(Directional.class, Material.REPEATER), "facing");
        denied(data(MultipleFacing.class, Material.VINE), "west");
        denied(data(MultipleFacing.class, Material.TRIPWIRE), "south");
        denied(data(BlockData.class, Material.WHEAT), "age");
        denied(data(Stairs.class, Material.BRICK_STAIRS), "type");
    }

    private static void keys(BlockData data, String... keys) {
        check(BuilderProperties.available(data).equals(List.of(keys)), "unexpected keys for " + data.getMaterial());
    }

    private static void denied(BlockData data, String key) {
        check(BuilderProperties.value(data, key) == null, "exposed " + key);
        check(BuilderProperties.cycle(data, key, false) == null, "edited " + key);
        check(BuilderProperties.cycle(data, key, true) == null, "reverse edited " + key);
    }

    private static void cycle(BlockData original, String key, String... values) {
        denied(original, "waterlogged");
        for (boolean backwards : List.of(false, true)) {
            BlockData current = original;
            for (int i = 1; i <= values.length; i++) {
                BlockData next = BuilderProperties.cycle(current, key, backwards);
                check(next != null && next != current, "missing independent clone for " + key);
                int index = Math.floorMod(backwards ? -i : i, values.length);
                check(values[index].equals(BuilderProperties.value(next, key)), "wrong cycle for " + key);
                check(values[0].equals(BuilderProperties.value(original, key)), "modified original " + key);
                if (next instanceof Waterlogged waterlogged) {
                    check(waterlogged.isWaterlogged(), "changed waterlogging");
                }
                current = next;
            }
        }
    }

    private static BlockData data(Class<? extends BlockData> type, Material material) {
        return data(type, material, new HashMap<>());
    }

    // Avoid creating server-owned Bukkit registries. Clone copies the values, and unexpected setters fail.
    private static BlockData data(Class<? extends BlockData> type, Material material, Map<String, Object> properties) {
        return (BlockData) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> switch (method.getName()) {
                    case "clone" -> data(type, material, new HashMap<>(properties));
                    case "getMaterial" -> material;
                    case "getAxes" -> Set.of(Axis.Z, Axis.Y, Axis.X);
                    case "getType" -> properties.getOrDefault("Type", Slab.Type.BOTTOM);
                    case "getHalf" -> properties.getOrDefault("Half", Bisected.Half.BOTTOM);
                    case "getShape" -> properties.getOrDefault("Shape", Stairs.Shape.STRAIGHT);
                    case "getFacing" -> properties.getOrDefault("Facing", BlockFace.NORTH);
                    case "getAxis" -> properties.getOrDefault("Axis", Axis.X);
                    case "isUp" -> properties.getOrDefault("Up", true);
                    case "isWaterlogged" -> true;
                    case "getHeight" -> properties.getOrDefault(args[0].toString(), Wall.Height.NONE);
                    case "hasFace" -> properties.getOrDefault(args[0].toString(), false);
                    case "setHeight", "setFace" -> properties.put(args[0].toString(), args[1]);
                    case "setAxis", "setFacing", "setType", "setUp", "setShape", "setHalf" ->
                            properties.put(method.getName().substring(3), args[0]);
                    default -> throw new AssertionError("unexpected access " + method);
                });
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
