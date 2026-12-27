package crabcraft.net.crabUtilities.awards;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

final class XpLevelReaderRegressionTest {

    public static void main(String[] args) throws Exception {
        Path directory = Files.createTempDirectory("crabcraft-xp-level");
        Path valid = directory.resolve("valid.dat");
        Path zero = directory.resolve("zero.dat");
        Path missingTag = directory.resolve("missing-tag.dat");
        Path negative = directory.resolve("negative.dat");
        Path malformed = directory.resolve("malformed.dat");

        try {
            writeLevel(valid, 42);
            check(SavedPlayerData.read(valid).xpLevel().orElse(-1) == 42,
                    "valid XP level was not read");

            writeLevel(zero, 0);
            Optional<Integer> zeroLevel = SavedPlayerData.read(zero).xpLevel();
            check(zeroLevel.isPresent() && zeroLevel.get() == 0,
                    "level zero was treated as missing");

            var nested = new CompoundTag();
            nested.putInt("XpLevel", 9000);
            var root = new CompoundTag();
            root.put("InventoryItem", nested);
            root.put("BukkitValues", nested.copy());
            NbtIo.writeCompressed(root, missingTag);
            check(SavedPlayerData.read(missingTag).xpLevel().isEmpty(),
                    "nested XP leaked into a player missing XpLevel");
            check(SavedPlayerData.read(missingTag).values().orElseThrow().getInt("XpLevel").orElse(-1) == 9000,
                    "missing player XP caused stored award values to be discarded");

            writeLevel(negative, -1);
            check(SavedPlayerData.read(negative).xpLevel().isEmpty(),
                    "negative XP level was accepted");

            check(SavedPlayerData.read(directory.resolve("absent.dat")).xpLevel().isEmpty(),
                    "missing player data returned a level");

            Files.writeString(malformed, "not compressed NBT");
            check(SavedPlayerData.read(malformed).xpLevel().isEmpty(),
                    "malformed player data escaped the reader");

            root.putInt("XpLevel", 4);
            byte[] payload = new byte[8192];
            new java.util.Random(42L).nextBytes(payload);
            root.putByteArray("UnrelatedData", payload);
            NbtIo.writeCompressed(root, malformed);
            var compressed = Files.readAllBytes(malformed);
            Files.write(malformed, java.util.Arrays.copyOf(compressed, compressed.length / 2));
            var incomplete = SavedPlayerData.read(malformed);
            check(incomplete.xpLevel().isEmpty() && incomplete.values().isEmpty(),
                    "truncated player save published partial scores");
        } finally {
            for (Path file : List.of(valid, zero, missingTag, negative, malformed)) {
                Files.deleteIfExists(file);
            }
            Files.deleteIfExists(directory);
        }
    }

    private static void writeLevel(Path path, int level) throws Exception {
        CompoundTag playerData = new CompoundTag();
        playerData.putInt("XpLevel", level);
        NbtIo.writeCompressed(playerData, path);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
