package crabcraft.net.crabUtilities;

import com.google.gson.JsonObject;
import crabcraft.net.crabUtilities.awards.EatingAwardSnapshot;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

final class StatsPushXpLevelRegressionTest {

    public static void main(String[] args) throws Exception {
        verifyCombinedSave();
        Path absentPlayerData = Path.of("absent-player.dat");

        var stats = new JsonObject();
        var live = new StatsPushTask.Snapshot(42, Map.of(), Map.of());
        check(StatsPushTask.resolveSnapshot(live, absentPlayerData, stats, 0).xp() == 42,
                "live Paper XP level was not used when player data was absent");
        check(StatsPushTask.resolveSnapshot(null, absentPlayerData, stats, 0).xp() == null,
                "offline player with no saved data returned an XP level");

        check(StatsPushTask.hasLiveXpLevelChanged(42, null),
                "first live XP snapshot would not trigger a push");
        check(StatsPushTask.hasLiveXpLevelChanged(43, 42),
                "changed live XP level would not trigger a push");
        check(!StatsPushTask.hasLiveXpLevelChanged(42, 42),
                "unchanged live XP level would trigger a push");
        check(!StatsPushTask.hasLiveXpLevelChanged(null, 42),
                "offline player was treated as a live XP change");

        long meals = 1 + new java.util.Random(583_207L).nextInt(90);
        var first = Map.of("eat_bread", new EatingAwardSnapshot(1, 2, meals, null));
        var next = Map.of("eat_bread", new EatingAwardSnapshot(1, 3, meals + 1, null));
        check(StatsPushTask.hasLiveEatingScoresChanged(Map.of(), null),
                "a first snapshot must be pushed even while historical totals are pending");
        check(StatsPushTask.hasLiveEatingScoresChanged(next, first),
                "eating must trigger a push before vanilla stats are saved");
        check(!StatsPushTask.hasLiveEatingScoresChanged(first, first),
                "unchanged meals must not trigger repeated pushes");
        check(!StatsPushTask.hasLiveEatingScoresChanged(
                        Map.of("eat_bread", new EatingAwardSnapshot(1, 4, meals, null)), first),
                "a newer observation of unchanged meals must not trigger a push");
        check(StatsPushTask.hasLiveEatingScoresChanged(
                        Map.of("eat_bread", new EatingAwardSnapshot(1, 4, meals, 100L)), first),
                "a historical correction must trigger a push");
        check(!StatsPushTask.hasLiveEatingScoresChanged(null, first),
                "an offline player was treated as a live meal change");

        var harvest = Map.of("harvest_honeycomb", 3L);
        check(StatsPushTask.resolveSnapshot(new StatsPushTask.Snapshot(42, Map.of(), harvest),
                        absentPlayerData, stats, 0).harvest().equals(harvest),
                "live harvest progress must not wait for a player-data save");
        check(StatsPushTask.resolveSnapshot(live, absentPlayerData, stats, 0).harvest().isEmpty(),
                "failed live harvest reads must not fall back to stale saved counters");
        check(StatsPushTask.resolveSnapshot(null, absentPlayerData, stats, 0).harvest().isEmpty(),
                "missing offline counters must not fabricate zero scores");
        check(StatsPushTask.hasLiveHarvestScoresChanged(harvest, null)
                        && StatsPushTask.hasLiveHarvestScoresChanged(harvest, Map.of("harvest_honeycomb", 0L)),
                "new harvests must trigger a stats push before vanilla stats are saved");
        check(!StatsPushTask.hasLiveHarvestScoresChanged(harvest, harvest)
                        && !StatsPushTask.hasLiveHarvestScoresChanged(null, harvest),
                "unchanged or offline harvests must not trigger repeated pushes");
    }

    private static void verifyCombinedSave() throws Exception {
        Path file = Files.createTempFile("award-snapshot", ".dat");
        try {
            var save = new CompoundTag();
            save.putInt("XpLevel", 17);
            var values = new CompoundTag();
            values.putLong("crabutilities:harvest_honeycomb_v1", 11L);
            values.putString("crabutilities:eating_awards_v1",
                    "{\"trackingStartedAt\":1000,\"meals\":{\"eat_bread\":3}}");
            save.put("BukkitValues", values);
            NbtIo.writeCompressed(save, file);
            long statsTime = Files.getLastModifiedTime(file).toMillis() + 100;
            var snapshot = StatsPushTask.resolveSnapshot(null, file, new JsonObject(), statsTime);
            check(snapshot.xp() == 17 && snapshot.harvest().get("harvest_honeycomb") == 11L
                            && snapshot.meals().get("eat_bread").meals() == 3
                            && snapshot.meals().get("eat_bread").capturedAt() == statsTime,
                    "offline award fields did not share the same complete save");
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
