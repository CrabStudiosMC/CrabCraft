package crabcraft.net.crabUtilities;

import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

final class StatsPushPathRegressionTest {

    public static void main(String[] args) throws IOException {
        Path levelDirectory = Path.of("server", "world");
        Path dimensionDirectory = levelDirectory.resolve("dimensions/minecraft/overworld");
        Path playersDirectory = StatsPushTask.playerStorageDirectory(levelDirectory);

        check(playersDirectory.equals(levelDirectory.resolve("players")),
                "player storage was not resolved from the level directory");
        check(!playersDirectory.startsWith(dimensionDirectory),
                "player storage was incorrectly resolved inside the dimension directory");
        check(playersDirectory.resolve("stats").equals(levelDirectory.resolve("players/stats")),
                "stats directory does not match the Minecraft 26.1 layout");
        check(playersDirectory.resolve("advancements")
                        .equals(levelDirectory.resolve("players/advancements")),
                "advancements directory does not match the Minecraft 26.1 layout");
        check(playersDirectory.resolve("data")
                        .equals(levelDirectory.resolve(LevelResource.PLAYER_DATA_DIR.id())),
                "player data directory does not match the Minecraft 26.2 layout");
        tracksIndependentAdvancementSaves();
    }

    private static void tracksIndependentAdvancementSaves() throws IOException {
        Path root = Files.createTempDirectory("crab-stats-scan");
        var stats = root.resolve("stats.json").toFile();
        var data = root.resolve("player.dat").toFile();
        var progress = root.resolve("advancements.json").toFile();
        try {
            Files.createFile(stats.toPath());
            Files.createFile(data.toPath());
            var before = StatsPushTask.SaveTimes.read(stats, data, progress);
            check(before.advancements() == 0L, "missing progress should not block the first stats push");
            Files.createFile(progress.toPath());
            var initial = StatsPushTask.SaveTimes.read(stats, data, progress);
            check(!initial.equals(before), "the first advancement was not detected");
            check(initial.equals(StatsPushTask.SaveTimes.read(stats, data, progress)), "unchanged saves were marked dirty");
            Files.setLastModifiedTime(progress.toPath(), FileTime.fromMillis(initial.advancements() + 10_000));
            var updated = StatsPushTask.SaveTimes.read(stats, data, progress);
            check(updated.stats() == initial.stats() && updated.playerData() == initial.playerData()
                            && !updated.equals(initial), "a criteria-only update was not detected");
        } finally {
            Files.deleteIfExists(progress.toPath());
            Files.deleteIfExists(data.toPath());
            Files.deleteIfExists(stats.toPath());
            Files.deleteIfExists(root);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
