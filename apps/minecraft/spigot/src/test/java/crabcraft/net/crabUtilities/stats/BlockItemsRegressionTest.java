package crabcraft.net.crabUtilities.stats;

import com.google.gson.GsonBuilder;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.BlockItem;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/** Keep the proxy and historical importer's block item list in sync with Paper. */
public final class BlockItemsRegressionTest {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var ids = BuiltInRegistries.ITEM.stream()
                .filter(BlockItem.class::isInstance)
                .map(item -> Objects.requireNonNull(BuiltInRegistries.ITEM.getKey(item)).toString())
                .sorted().toList();
        if (SharedConstants.getProtocolVersion() == 777) {
            if (args.length > 1) throw new AssertionError("Regenerate the shared catalogue with Paper 26.4.1");
            var catalogue = new GsonBuilder().create().fromJson(Files.readString(Path.of(args[0])), String[].class);
            if (!java.util.Set.of(catalogue).containsAll(ids)) {
                throw new AssertionError("The shared block catalogue is missing a 26.3 block item");
            }
            return;
        }
        if (!ids.contains("minecraft:snow_bricks") || ids.contains("minecraft:ice_ball")) {
            throw new AssertionError("Unexpected block item registry");
        }
        String expected = new GsonBuilder().setPrettyPrinting().create().toJson(ids) + "\n";
        Path path = Path.of(args[0]);
        if (args.length == 2 && args[1].equals("--write")) {
            Files.writeString(path, expected);
        } else if (!Files.readString(path).replace("\r\n", "\n").equals(expected)) {
            throw new AssertionError("Regenerate block-items.json with "
                    + "./gradlew :spigot:blockItemsRegressionTest -PwriteBlockItems");
        }
    }
}
