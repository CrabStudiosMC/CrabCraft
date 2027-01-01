package crabcraft.net.crabUtilities.velocity.advancements;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.zaxxer.hikari.HikariDataSource;
import crabcraft.net.crabUtilities.velocity.api.Leaderboard;
import crabcraft.net.crabUtilities.velocity.db.CurrentSeason;
import org.slf4j.Logger;

import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;

public final class AdvancementQueryService {

    private static final String FILTER = """
            WHERE p.season = ? AND p.completed = true AND p.advancement_id = ANY (?)
              AND EXISTS (SELECT 1 FROM players eligible_player
                          WHERE eligible_player.minecraft_uuid = p.minecraft_uuid
                            AND eligible_player.is_discord_member = true AND %s)
            """.formatted(Leaderboard.VISIBILITY);
    private static final String PAGE = """
            SELECT p.minecraft_uuid, u.minecraft_username, u.nickname, u.awards_excluded AS hidden,
                   COUNT(*)::int AS completed
            FROM player_advancements p LEFT JOIN players u ON u.minecraft_uuid = p.minecraft_uuid
            %s GROUP BY p.minecraft_uuid, u.minecraft_username, u.nickname, u.awards_excluded
            ORDER BY completed DESC, p.minecraft_uuid LIMIT ? OFFSET ?
            """.formatted(FILTER);

    private final HikariDataSource dataSource;
    private final Logger logger;
    private final AdvancementRegistry registry;

    public AdvancementQueryService(HikariDataSource dataSource, Logger logger,
                                    AdvancementRegistry registry) {
        this.dataSource = dataSource;
        this.logger = logger;
        this.registry = registry;
    }

    public JsonObject getPlayerAdvancements(String uuid, String seasonParam) {
        String season = CurrentSeason.forQuery(dataSource, logger, seasonParam);
        if (season == null) return null;

        try (Connection conn = dataSource.getConnection()) {
            var response = Leaderboard.profile(conn, uuid);
            // The legacy writer recorded timestamps even for unfinished advancements.
            // An absent key means unfinished, a present null means no known completion time.
            Map<String, Integer> completions = new HashMap<>();
            try (PreparedStatement stmt = conn.prepareStatement("""
                    SELECT advancement_id, completed, completed_at
                    FROM player_advancements
                    WHERE minecraft_uuid = ? AND season = ?
                      AND advancement_id NOT LIKE 'minecraft:recipes/%'
                    """)) {
                stmt.setString(1, uuid);
                stmt.setString(2, season);
                try (ResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        if (!rs.getBoolean("completed")) continue;
                        String id = rs.getString("advancement_id");
                        int timestamp = rs.getInt("completed_at");
                        completions.put(id, rs.wasNull() ? null : timestamp);
                    }
                }
            }

            JsonObject advancements = new JsonObject();
            int completed = 0;

            for (Map.Entry<String, JsonObject> regEntry : registry.getAll().entrySet()) {
                String advId = regEntry.getKey();
                JsonObject meta = regEntry.getValue();

                boolean done = completions.containsKey(advId);
                if (done) completed++;

                JsonObject entry = new JsonObject();
                entry.addProperty("name", meta.get("name").getAsString());
                entry.addProperty("description", meta.get("description").getAsString());
                entry.addProperty("category", meta.get("category").getAsString());
                entry.addProperty("completed", done);
                entry.addProperty("completed_at", completions.get(advId));
                advancements.add(advId, entry);
            }

            response.addProperty("completed", completed);
            response.addProperty("total", registry.getTotal());
            response.add("advancements", advancements);
            return response;
        } catch (SQLException e) {
            logger.error("Failed to load advancements for uuid={}", uuid, e);
            return null;
        }
    }

    public JsonObject getAdvancementLeaderboard(String seasonParam, int limit, int offset,
                                                String category) {
        return getAdvancementLeaderboard(seasonParam, limit, offset, category, false);
    }

    public JsonObject getAdvancementLeaderboard(String seasonParam, int limit, int offset,
                                                String category, boolean showHidden) {
        String season = CurrentSeason.forQuery(dataSource, logger, seasonParam);
        if (season == null) return null;
        var page = new Leaderboard.Page(limit, offset);

        boolean validCategory = registry.isValidCategory(category);
        String categoryPrefix = validCategory ? "minecraft:" + category + "/" : null;
        String[] registeredAdvancementIds = registry.getAll().keySet().stream()
                .filter(id -> !validCategory || id.startsWith(categoryPrefix))
                .toArray(String[]::new);

        int total = 0;
        JsonArray leaderboard = new JsonArray();
        try (Connection conn = dataSource.getConnection()) {
            Array registeredIds = conn.createArrayOf("text", registeredAdvancementIds);
            try {
                try (var stmt = conn.prepareStatement(
                        "SELECT COUNT(DISTINCT p.minecraft_uuid)::int FROM player_advancements p " + FILTER)) {
                    stmt.setString(1, season);
                    stmt.setArray(2, registeredIds);
                    stmt.setBoolean(3, showHidden);
                    try (ResultSet rs = stmt.executeQuery()) {
                        if (rs.next()) total = rs.getInt(1);
                    }
                }

                try (var stmt = conn.prepareStatement(PAGE)) {
                    stmt.setString(1, season);
                    stmt.setArray(2, registeredIds);
                    stmt.setBoolean(3, showHidden);
                    page.bind(stmt, 4);
                    try (ResultSet rs = stmt.executeQuery()) {
                        int rank = page.offset();
                        while (rs.next()) {
                            rank++;
                            JsonObject entry = new JsonObject();
                            entry.addProperty("rank", rank);
                            Leaderboard.addIdentity(entry, rs);
                            entry.addProperty("completed", rs.getInt("completed"));
                            leaderboard.add(entry);
                        }
                    }
                }
            } finally {
                registeredIds.free();
            }
        } catch (SQLException e) {
            logger.error("Failed to load advancement leaderboard", e);
        }

        JsonObject response = page.addTo(new JsonObject(), leaderboard, total);
        response.addProperty("totalAdvancements", registeredAdvancementIds.length);
        if (validCategory) response.addProperty("category", category);
        return response;
    }
}
