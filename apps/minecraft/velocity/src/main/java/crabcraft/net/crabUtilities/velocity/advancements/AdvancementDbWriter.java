package crabcraft.net.crabUtilities.velocity.advancements;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class AdvancementDbWriter {

    private static final String UPSERT_ADVANCEMENT = """
        INSERT INTO player_advancements
            (minecraft_uuid, season, advancement_id, completed, completed_at)
        VALUES (?, ?, ?, ?, ?)
        ON CONFLICT (minecraft_uuid, season, advancement_id) DO UPDATE SET
            completed = EXCLUDED.completed,
            completed_at = CASE
                WHEN NOT EXCLUDED.completed THEN NULL
                WHEN player_advancements.completed THEN COALESCE(EXCLUDED.completed_at, player_advancements.completed_at)
                ELSE EXCLUDED.completed_at
            END
        """;

    private static final DateTimeFormatter MC_DATE_FORMAT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss Z", Locale.ROOT)
                    .withResolverStyle(ResolverStyle.STRICT);

    // The progress file stores earned criteria but omits their requirement groups.
    // These displayed 26.4.1 advancements require every criterion. Other vanilla
    // advancements take the first matching criterion, except for salvage_sherd.
    private static final Set<String> REQUIRE_ALL = Set.of(
            "minecraft:adventure/adventuring_time",
            "minecraft:adventure/kill_all_mobs",
            "minecraft:adventure/trim_with_all_exclusive_armor_patterns",
            "minecraft:husbandry/balanced_diet",
            "minecraft:husbandry/bred_all_animals",
            "minecraft:husbandry/complete_catalogue",
            "minecraft:husbandry/leash_all_frog_variants",
            "minecraft:husbandry/whole_pack",
            "minecraft:nether/explore_nether");

    private final HikariDataSource dataSource;
    private final Logger logger;

    public AdvancementDbWriter(HikariDataSource dataSource, Logger logger) {
        this.dataSource = dataSource;
        this.logger = logger;
    }

    public void writeForPlayer(String uuid, String season, JsonObject advancements) {
        if (advancements == null || advancements.size() == 0) return;
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                upsertAdvancements(conn, uuid, season, advancements);
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        } catch (SQLException e) {
            logger.error("Failed to write advancements for uuid={}", uuid, e);
        }
    }

    private void upsertAdvancements(Connection conn, String uuid, String season,
                                     JsonObject advancements) throws SQLException {
        try (PreparedStatement stmt = conn.prepareStatement(UPSERT_ADVANCEMENT)) {
            for (Map.Entry<String, JsonElement> entry : advancements.entrySet()) {
                String advId = entry.getKey();
                if (advId.equals("DataVersion") || !entry.getValue().isJsonObject()) continue;
                // Recipe unlocks from the server's data packs are absent from the advancement catalogue.
                if (advId.startsWith("minecraft:recipes/") || advId.startsWith("purpur:recipe/")
                        || advId.startsWith("master_recipes:recipe/")) continue;

                JsonObject adv = entry.getValue().getAsJsonObject();
                boolean done = adv.has("done") && adv.get("done").getAsBoolean();
                Integer completedAt = done ? parseCompletedAt(advId, adv) : null;

                stmt.setString(1, uuid);
                stmt.setString(2, season);
                stmt.setString(3, advId);
                stmt.setBoolean(4, done);
                if (completedAt != null) {
                    stmt.setInt(5, completedAt);
                } else {
                    stmt.setNull(5, java.sql.Types.INTEGER);
                }
                stmt.addBatch();
            }
            stmt.executeBatch();
        }
    }

    private static Integer parseCompletedAt(String id, JsonObject adv) {
        if (!adv.has("criteria") || !adv.get("criteria").isJsonObject()) return null;
        JsonObject criteria = adv.getAsJsonObject("criteria");
        boolean requireAll = REQUIRE_ALL.contains(id);
        boolean salvage = id.equals("minecraft:adventure/salvage_sherd");
        Integer earned = null;
        for (Map.Entry<String, JsonElement> criterion : criteria.entrySet()) {
            if (salvage && criterion.getKey().equals("has_sherd")) continue;
            Integer time = criterionTime(criterion.getValue());
            if (time == null) {
                if (requireAll) return null;
                continue;
            }
            if (earned == null || (requireAll ? time > earned : time < earned)) earned = time;
        }
        if (salvage) {
            // The player needs both a sherd and any one of the archaeology sources.
            Integer sherd = criterionTime(criteria.get("has_sherd"));
            return earned == null || sherd == null ? null : Math.max(earned, sherd);
        }
        return earned;
    }

    private static Integer criterionTime(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) return null;
        try {
            long epoch = OffsetDateTime.parse(value.getAsString(), MC_DATE_FORMAT).toEpochSecond();
            return Math.toIntExact(epoch);
        } catch (DateTimeParseException | ArithmeticException invalidTime) {
            return null;
        }
    }
}
