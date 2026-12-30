package crabcraft.net.crabUtilities.builderstick;

import org.bukkit.Axis;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.Orientable;
import org.bukkit.block.data.type.Chain;
import org.bukkit.block.data.type.Fence;
import org.bukkit.block.data.type.GlassPane;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.Wall;

import java.util.List;
import java.util.Locale;

/** Only exposes geometry. The same check gates selection, display and mutation. */
final class BuilderProperties {
    private static final List<BlockFace> CARDINALS = List.of(
            BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST);
    private static final List<String> SIDES = List.of("north", "east", "south", "west");
    private static final List<Axis> AXES = List.of(Axis.X, Axis.Y, Axis.Z);
    private static final List<Stairs.Shape> SHAPES = List.of(
            Stairs.Shape.STRAIGHT, Stairs.Shape.INNER_LEFT, Stairs.Shape.INNER_RIGHT,
            Stairs.Shape.OUTER_LEFT, Stairs.Shape.OUTER_RIGHT);
    private static final List<Wall.Height> HEIGHTS = List.of(Wall.Height.NONE, Wall.Height.LOW, Wall.Height.TALL);

    private BuilderProperties() {
    }

    static List<String> available(BlockData data) {
        if (data instanceof Stairs) {
            return List.of("facing", "half", "shape");
        }
        if (data instanceof Slab slab && slab.getType() != Slab.Type.DOUBLE) {
            return List.of("type");
        }
        if (data instanceof Wall) {
            return List.of("north", "east", "south", "west", "up");
        }
        // Paper uses Fence for iron and copper bars too. Other MultipleFacing
        // blocks include vines, tripwire and sculk, whose faces affect gameplay.
        if (data instanceof Fence || data instanceof GlassPane) {
            return SIDES;
        }
        if (data instanceof Orientable axis && (data instanceof Chain || isPillar(data.getMaterial()))
                && axis.getAxes().containsAll(AXES)) {
            return List.of("axis");
        }
        if (data instanceof Directional && isDecorativeFacing(data.getMaterial())) {
            return List.of("facing");
        }
        return List.of();
    }

    private static boolean isPillar(Material material) {
        // Orientable also includes functional blocks such as portals and creaking hearts.
        String name = material.name();
        return name.endsWith("_LOG") || name.endsWith("_WOOD") || name.endsWith("_HYPHAE")
                || name.endsWith("_STEM") || name.endsWith("_PILLAR") || name.endsWith("_FROGLIGHT")
                || material == Material.BAMBOO_BLOCK || material == Material.STRIPPED_BAMBOO_BLOCK
                || material == Material.HAY_BLOCK || material == Material.BONE_BLOCK
                || material == Material.BASALT || material == Material.POLISHED_BASALT
                || material == Material.DEEPSLATE || material == Material.MUDDY_MANGROVE_ROOTS;
    }

    private static boolean isDecorativeFacing(Material material) {
        return material == Material.CARVED_PUMPKIN || material == Material.JACK_O_LANTERN
                || material.name().endsWith("_GLAZED_TERRACOTTA");
    }

    static BlockData cycle(BlockData data, String key, boolean backwards) {
        if (key == null || !available(data).contains(key)) {
            return null;
        }
        BlockData copy = data.clone();
        switch (key) {
            case "facing" -> {
                Directional facing = (Directional) copy;
                facing.setFacing(next(CARDINALS, facing.getFacing(), backwards));
            }
            case "half" -> {
                Stairs stairs = (Stairs) copy;
                stairs.setHalf(stairs.getHalf() == Bisected.Half.TOP ? Bisected.Half.BOTTOM : Bisected.Half.TOP);
            }
            case "shape" -> {
                Stairs stairs = (Stairs) copy;
                stairs.setShape(next(SHAPES, stairs.getShape(), backwards));
            }
            case "type" -> {
                Slab slab = (Slab) copy;
                slab.setType(slab.getType() == Slab.Type.TOP ? Slab.Type.BOTTOM : Slab.Type.TOP);
            }
            case "axis" -> {
                Orientable axis = (Orientable) copy;
                axis.setAxis(next(AXES, axis.getAxis(), backwards));
            }
            case "up" -> {
                Wall wall = (Wall) copy;
                wall.setUp(!wall.isUp());
            }
            case "north", "east", "south", "west" -> {
                BlockFace face = CARDINALS.get(SIDES.indexOf(key));
                if (copy instanceof Wall wall) {
                    wall.setHeight(face, next(HEIGHTS, wall.getHeight(face), backwards));
                } else {
                    MultipleFacing sides = (MultipleFacing) copy;
                    sides.setFace(face, !sides.hasFace(face));
                }
            }
            default -> { return null; }
        }
        return copy;
    }

    static String value(BlockData data, String key) {
        if (key == null || !available(data).contains(key)) {
            return null;
        }
        Object result = switch (key) {
            case "facing" -> ((Directional) data).getFacing();
            case "half" -> ((Stairs) data).getHalf();
            case "shape" -> ((Stairs) data).getShape();
            case "type" -> ((Slab) data).getType();
            case "axis" -> ((Orientable) data).getAxis();
            case "up" -> ((Wall) data).isUp();
            default -> {
                BlockFace face = CARDINALS.get(SIDES.indexOf(key));
                if (data instanceof Wall wall) {
                    yield wall.getHeight(face);
                }
                yield ((MultipleFacing) data).hasFace(face);
            }
        };
        return result.toString().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private static <T> T next(List<T> values, T current, boolean backwards) {
        return values.get(Math.floorMod(values.indexOf(current) + (backwards ? -1 : 1), values.size()));
    }
}
