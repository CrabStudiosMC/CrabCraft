package crabcraft.net.crabUtilities.velocity.advancements;

import com.google.gson.JsonParser;
import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;

import java.lang.reflect.Proxy;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class AdvancementLeaderboardRegressionTest {

    public static void main(String[] args) {
        CapturingDataSource dataSource = new CapturingDataSource();
        Logger logger = proxy(Logger.class,
                (proxy, method, methodArgs) -> defaultValue(method.getReturnType()));
        AdvancementRegistry registry = new AdvancementRegistry(logger);
        AdvancementQueryService queries = new AdvancementQueryService(
                dataSource, logger, registry);

        var all = queries.getAdvancementLeaderboard("7", 100, 0, null);
        check(all.get("totalAdvancements").getAsInt() == 127, "full leaderboard has the wrong denominator");

        check(dataSource.sql.size() == 2, "expected both leaderboard queries to run");
        check(dataSource.sql.stream().allMatch(sql -> sql.contains("= any (?)")),
                "a leaderboard query does not filter against the advancement registry");
        check(dataSource.sql.stream().allMatch(sql -> sql.contains("is_discord_member")),
                "a leaderboard query does not exclude departed Discord members");
        check(dataSource.sql.stream().allMatch(sql -> sql.contains("last_mc_login_at")),
                "a leaderboard query does not exclude inactive players");
        check(dataSource.sql.stream().allMatch(sql -> sql.contains("2592000")),
                "a leaderboard query does not use the 30-day window");
        check(dataSource.sql.stream().allMatch(sql -> sql.contains(
                        "(? or (eligible_player.awards_excluded = false and eligible_player.last_mc_login_at")),
                "the visibility flag must control both manual exclusions and the recent-login cutoff");
        check(dataSource.visibility.equals(List.of(false, false)), "hidden entries are enabled by default");
        check(dataSource.boundAdvancementIds.size() == 2,
                "the registry IDs were not bound to both leaderboard queries");
        check(dataSource.boundAdvancementIds.stream().allMatch(ids -> ids.size() == 127),
                "the full leaderboard did not bind all 127 registered advancements");
        check(dataSource.boundAdvancementIds.stream()
                        .noneMatch(ids -> ids.contains("custom:extra_advancement")),
                "an unregistered advancement could contribute to the leaderboard");

        dataSource.clear();
        queries.getAdvancementLeaderboard("7", 100, 0, "adventure");

        check(dataSource.boundAdvancementIds.size() == 2 && dataSource.boundAdvancementIds.stream()
                        .allMatch(ids -> ids.size() == 48 && ids.contains("minecraft:adventure/what_goes_around_comes_around")),
                "the Adventure leaderboard must include the Frostbite advancement in both queries");
        check(dataSource.boundAdvancementIds.stream().flatMap(List::stream)
                        .allMatch(id -> id.startsWith("minecraft:adventure/")),
                "the Adventure leaderboard bound an advancement from another category");

        dataSource.clear();
        var result = queries.getAdvancementLeaderboard("7", 25, 25, "adventure", true);
        check(result.get("totalAdvancements").getAsInt() == 48, "Adventure has the wrong denominator");
        check(dataSource.visibility.equals(List.of(true, true)), "count and page disagree on hidden visibility");
        var hidden = result.getAsJsonArray("leaderboard").get(0).getAsJsonObject();
        check(hidden.get("rank").getAsInt() == 26, "hidden entry lost its paginated position");
        check(hidden.get("hidden").getAsBoolean(), "hidden entry lost its marker");
        check(hidden.get("uuid").isJsonNull() && hidden.get("nickname").isJsonNull(), "hidden identity leaked");
        check(hidden.get("username").getAsString().equals("Hidden player"), "hidden name was not redacted");
        check(!result.toString().contains(dataSource.hiddenIdentity), "hidden identity appears elsewhere in the response");

        dataSource.clear();
        verifyCompletionTimes(dataSource, logger, queries);
    }

    private static void verifyCompletionTimes(CapturingDataSource dataSource, Logger logger,
                                              AdvancementQueryService queries) {
        String uuid = UUID.randomUUID().toString();
        var writer = new AdvancementDbWriter(dataSource, logger);
        var progress = JsonParser.parseString("""
                {
                  "minecraft:adventure/kill_a_mob": {"done":true,"criteria":{
                    "minecraft:frostbite":"2026-12-27 02:00:00 +0000",
                    "minecraft:zombie":"2026-12-27 06:30:00 +0530"}},
                  "minecraft:adventure/kill_all_mobs": {"done":true,"criteria":{
                    "minecraft:frostbite":"2026-12-26 21:00:00 -0500",
                    "minecraft:zombie":"2026-12-27 01:00:00 +0000"}},
                  "minecraft:adventure/adventuring_time": {"done":true,"criteria":{
                    "minecraft:plains":"2026-12-27 01:00:00 +0000",
                    "minecraft:ice_caves":"2026-12-27 02:00:00 +0000"}},
                  "minecraft:adventure/what_goes_around_comes_around": {"done":true,"criteria":{
                    "kill_frostbite_with_ice_ball":"2026-12-27 03:00:00 +0100"}},
                  "minecraft:adventure/salvage_sherd": {"done":true,"criteria":{
                    "desert_well":"2026-12-27 01:00:00 +0000",
                    "has_sherd":"2026-12-27 02:00:00 +0000",
                    "desert_pyramid":"2026-12-27 03:00:00 +0000"}},
                  "minecraft:nether/explore_nether": {"done":true,"criteria":{
                    "minecraft:nether_wastes":"2026-12-27 01:00:00 +0000",
                    "minecraft:warped_forest":"invalid"}},
                  "minecraft:story/root": {"done":true,"criteria":{"crafting_table":"2040-01-01 00:00:00 +0000"}}
                }
                """).getAsJsonObject();
        writer.writeForPlayer(uuid, "7", progress);
        int first = (int) Instant.parse("2026-12-27T01:00:00Z").getEpochSecond();
        int last = first + 3600;
        var times = dataSource.boundCompletionTimes;
        check(times.get("minecraft:adventure/kill_a_mob") == first, "an alternative kill moved Monster Hunter");
        check(times.get("minecraft:adventure/kill_all_mobs") == last, "Monsters Hunted ignored the last kill");
        check(times.get("minecraft:adventure/adventuring_time") == last, "Ice Caves did not finish Adventuring Time");
        check(times.get("minecraft:adventure/what_goes_around_comes_around") == last,
                "the Ice Ball completion lost its UTC offset");
        check(times.get("minecraft:adventure/salvage_sherd") == last, "the two sherd requirements were not combined");
        check(times.size() == 7 && times.get("minecraft:nether/explore_nether") == null
                        && times.get("minecraft:story/root") == null,
                "a missing or out-of-range criterion produced a misleading timestamp");

        progress.getAsJsonObject("minecraft:adventure/kill_all_mobs").addProperty("done", false);
        writer.writeForPlayer(uuid, "7", progress);
        check(times.get("minecraft:adventure/kill_all_mobs") == null
                        && dataSource.sql.getFirst().contains("when not excluded.completed then null"),
                "a completed-to-incomplete transition kept its timestamp");

        var entries = queries.getPlayerAdvancements(uuid, "7").getAsJsonObject("advancements");
        check(entries.getAsJsonObject("minecraft:adventure/kill_all_mobs").get("completed_at").isJsonNull(),
                "the API exposed a stale completion date from a pre-upgrade row");
        check(entries.getAsJsonObject("minecraft:adventure/kill_a_mob").get("completed_at").getAsInt() == first,
                "the API hid an earned completion date");
    }

    private static final class CapturingDataSource extends HikariDataSource {
        private final List<String> sql = new ArrayList<>();
        private final List<Boolean> visibility = new ArrayList<>();
        private final String hiddenIdentity = UUID.randomUUID().toString();
        private final List<List<String>> boundAdvancementIds = new ArrayList<>();
        private final Map<String, Integer> boundCompletionTimes = new HashMap<>();

        @Override
        public Connection getConnection() {
            return proxy(Connection.class, (proxy, method, args) -> switch (method.getName()) {
                case "createArrayOf" -> sqlArray((Object[]) args[1]);
                case "prepareStatement" -> preparedStatement((String) args[0]);
                default -> defaultValue(method.getReturnType());
            });
        }

        private Array sqlArray(Object[] values) {
            List<String> ids = Arrays.stream(values).map(String::valueOf).toList();
            return proxy(Array.class, (proxy, method, args) -> switch (method.getName()) {
                case "getArray" -> values;
                case "toString" -> ids.toString();
                default -> defaultValue(method.getReturnType());
            });
        }

        private PreparedStatement preparedStatement(String rawSql) {
            String normalized = rawSql.toLowerCase().replaceAll("\\s+", " ").trim();
            sql.add(normalized);
            if (normalized.startsWith("insert into player_advancements")) return captureProgress();
            boolean[] showHidden = {false};
            return proxy(PreparedStatement.class, (proxy, method, args) -> switch (method.getName()) {
                case "setArray" -> {
                    Object[] values = (Object[]) ((Array) args[1]).getArray();
                    boundAdvancementIds.add(
                            Arrays.stream(values).map(String::valueOf).toList());
                    yield null;
                }
                case "setBoolean" -> {
                    showHidden[0] = (boolean) args[1];
                    visibility.add(showHidden[0]);
                    yield null;
                }
                case "executeQuery" -> normalized.startsWith("select advancement_id")
                        ? legacyProgress() : resultSet(normalized.startsWith("select count"), showHidden[0]);
                default -> defaultValue(method.getReturnType());
            });
        }

        private PreparedStatement captureProgress() {
            Object[] params = new Object[6];
            return proxy(PreparedStatement.class, (proxy, method, args) -> {
                switch (method.getName()) {
                    case "setString", "setInt", "setBoolean" -> params[(int) args[0]] = args[1];
                    case "setNull" -> params[(int) args[0]] = null;
                    case "addBatch" -> boundCompletionTimes.put((String) params[3], (Integer) params[5]);
                }
                return defaultValue(method.getReturnType());
            });
        }

        private ResultSet legacyProgress() {
            // The old writer saved the first kill for both advancements, including the unfinished one.
            String[] ids = {"minecraft:adventure/kill_a_mob", "minecraft:adventure/kill_all_mobs"};
            int[] row = {-1};
            return proxy(ResultSet.class, (proxy, method, args) -> switch (method.getName()) {
                case "next" -> ++row[0] < ids.length;
                case "getString" -> ids[row[0]];
                case "getBoolean" -> row[0] == 0;
                case "getInt" -> boundCompletionTimes.get(ids[0]);
                default -> defaultValue(method.getReturnType());
            });
        }

        private ResultSet resultSet(boolean countQuery, boolean showHidden) {
            boolean[] unread = {countQuery || showHidden};
            return proxy(ResultSet.class, (proxy, method, args) -> switch (method.getName()) {
                case "next" -> {
                    boolean hasNext = unread[0];
                    unread[0] = false;
                    yield hasNext;
                }
                case "getInt" -> 1;
                case "getBoolean" -> showHidden;
                case "getString" -> hiddenIdentity;
                default -> defaultValue(method.getReturnType());
            });
        }

        private void clear() {
            sql.clear();
            visibility.clear();
            boundAdvancementIds.clear();
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler);
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive() || type == void.class) return null;
        if (type == boolean.class) return false;
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        if (type == char.class) return '\0';
        throw new AssertionError("Unhandled primitive " + type);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
