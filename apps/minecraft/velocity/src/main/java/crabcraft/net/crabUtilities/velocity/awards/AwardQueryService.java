package crabcraft.net.crabUtilities.velocity.awards;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.zaxxer.hikari.HikariDataSource;
import crabcraft.net.crabUtilities.velocity.api.Leaderboard;
import crabcraft.net.crabUtilities.velocity.db.CurrentSeason;
import org.slf4j.Logger;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;

public final class AwardQueryService {
    private static final List<String> AWARD_FIELDS = List.of("id", "title", "description", "unit", "bucket", "icon");
    private static final String DEFINITIONS = "SELECT " + String.join(", ", AWARD_FIELDS) + " FROM awards WHERE ";
    private static final String ELIGIBLE = """
            scores.season = ? AND scores.score > 0
              AND NOT EXISTS (SELECT 1 FROM player_alts alt WHERE alt.minecraft_uuid = scores.minecraft_uuid)
              AND EXISTS (
                  SELECT 1 FROM players eligible_player
                  WHERE eligible_player.minecraft_uuid = scores.minecraft_uuid
                    AND eligible_player.is_discord_member = true
                    AND %s
              )
            """;
    private static final String LIST_FILTER = ELIGIBLE.formatted(Leaderboard.VISIBILITY);
    private static final String AWARD_ROWS = "FROM player_award_scores scores WHERE scores.award_id = ? AND " + LIST_FILTER;
    private static final String RANKED = """
            SELECT scores.award_id, scores.minecraft_uuid, scores.score,
                   RANK() OVER (PARTITION BY scores.award_id ORDER BY scores.score DESC) AS rank
            FROM player_award_scores scores WHERE
            """;
    // Personal profiles always use public-only ranks. The optional hidden-player flag is list-only.
    private static final String PUBLIC_RANKS = RANKED + ELIGIBLE.formatted(Leaderboard.PUBLIC_PLAYER);
    private static final String LIST_RANKS = RANKED + LIST_FILTER;
    private static final String CROWNS = """
            WITH ranked_scores AS (%s),
            crowns AS (
                SELECT minecraft_uuid,
                       COUNT(*) FILTER (WHERE rank = 1)::int AS gold,
                       COUNT(*) FILTER (WHERE rank = 2)::int AS silver,
                       COUNT(*) FILTER (WHERE rank = 3)::int AS bronze,
                       SUM(CASE rank WHEN 1 THEN 5 WHEN 2 THEN 3 ELSE 1 END)::int AS crown_score
                FROM ranked_scores WHERE rank <= 3
                GROUP BY minecraft_uuid
            )
            """;
    private static final String PLAYER_CROWN = CROWNS.formatted(PUBLIC_RANKS) + """
            SELECT * FROM (
                SELECT *, RANK() OVER (ORDER BY crown_score DESC, gold DESC, silver DESC) AS rank
                FROM crowns
            ) ranked WHERE minecraft_uuid = ? LIMIT 1
            """;
    private static final String CROWN_PAGE = CROWNS.formatted(LIST_RANKS) + """
            SELECT crowns.minecraft_uuid, u.minecraft_username, u.nickname, u.awards_excluded AS hidden,
                   crowns.gold, crowns.silver, crowns.bronze, crowns.crown_score
            FROM crowns LEFT JOIN players u ON u.minecraft_uuid = crowns.minecraft_uuid
            ORDER BY crowns.crown_score DESC, crowns.gold DESC, crowns.silver DESC, crowns.minecraft_uuid
            LIMIT ? OFFSET ?
            """;

    private static final String LEADERS = """
            SELECT DISTINCT ON (scores.award_id)
                   scores.award_id, scores.minecraft_uuid, u.minecraft_username, u.nickname,
                   u.awards_excluded AS hidden, scores.score AS best_score
            FROM player_award_scores scores LEFT JOIN players u ON u.minecraft_uuid = scores.minecraft_uuid
            WHERE %s ORDER BY scores.award_id, scores.score DESC, scores.minecraft_uuid
            """.formatted(LIST_FILTER);

    private static final String AWARD_PAGE = """
            SELECT ranked.minecraft_uuid, u.minecraft_username, u.nickname, u.awards_excluded AS hidden,
                   ranked.score, ranked.rnk, CASE WHEN ranked.rnk <= 3 THEN ranked.rnk::int ELSE 0 END AS medal
            FROM (
                SELECT scores.minecraft_uuid, scores.score, RANK() OVER (ORDER BY scores.score DESC) AS rnk
                %s
            ) ranked LEFT JOIN players u ON u.minecraft_uuid = ranked.minecraft_uuid
            ORDER BY ranked.score DESC, ranked.minecraft_uuid LIMIT ? OFFSET ?
            """.formatted(AWARD_ROWS);

    private final HikariDataSource dataSource;
    private final Logger logger;

    public AwardQueryService(HikariDataSource dataSource, Logger logger) {
        this.dataSource = dataSource;
        this.logger = logger;
    }

    private static JsonObject award(ResultSet row) throws SQLException {
        JsonObject award = new JsonObject();
        for (String field : AWARD_FIELDS) award.addProperty(field, row.getString(field));
        return award;
    }

    public JsonObject getAllAwards(String seasonParam) {
        return getAllAwards(seasonParam, false);
    }

    public JsonObject getAllAwards(String seasonParam, boolean showHidden) {
        String season = CurrentSeason.forQuery(dataSource, logger, seasonParam);
        if (season == null) return null;
        JsonArray awards = new JsonArray();
        try (Connection conn = dataSource.getConnection()) {
            var leaders = new HashMap<String, JsonObject>();
            try (var stmt = conn.prepareStatement(LEADERS)) {
                stmt.setString(1, season);
                stmt.setBoolean(2, showHidden);
                try (var rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        JsonObject leader = new JsonObject();
                        Leaderboard.addIdentity(leader, rs);
                        leader.addProperty("score", rs.getDouble("best_score"));
                        leaders.put(rs.getString("award_id"), leader);
                    }
                }
            }
            try (var stmt = conn.prepareStatement(DEFINITIONS + "enabled = true ORDER BY bucket, sort_order, title");
                 var rs = stmt.executeQuery()) {
                while (rs.next()) {
                    var definition = award(rs);
                    definition.add("leader", leaders.get(rs.getString("id")));
                    awards.add(definition);
                }
            }
        } catch (SQLException e) {
            logger.error("Failed to load awards overview", e);
        }
        JsonObject response = new JsonObject();
        response.add("awards", awards);
        return response;
    }

    public JsonObject getAwardLeaderboard(String awardId, String seasonParam, int limit, int offset) {
        return getAwardLeaderboard(awardId, seasonParam, limit, offset, false);
    }

    public JsonObject getAwardLeaderboard(String awardId, String seasonParam, int limit, int offset, boolean showHidden) {
        String season = CurrentSeason.forQuery(dataSource, logger, seasonParam);
        if (season == null) return null;
        var page = new Leaderboard.Page(limit, offset);
        try (Connection conn = dataSource.getConnection()) {
            JsonObject response = new JsonObject();
            try (var stmt = conn.prepareStatement(DEFINITIONS + "id = ? AND enabled = true LIMIT 1")) {
                stmt.setString(1, awardId);
                try (var rs = stmt.executeQuery()) {
                    if (!rs.next()) return Leaderboard.notFound();
                    response.add("award", award(rs));
                }
            }

            int total;
            try (var stmt = conn.prepareStatement("SELECT COUNT(*)::int " + AWARD_ROWS)) {
                stmt.setString(1, awardId);
                stmt.setString(2, season);
                stmt.setBoolean(3, showHidden);
                try (var rs = stmt.executeQuery()) {
                    total = rs.next() ? rs.getInt(1) : 0;
                }
            }

            JsonArray leaderboard = new JsonArray();
            try (var stmt = conn.prepareStatement(AWARD_PAGE)) {
                stmt.setString(1, awardId);
                stmt.setString(2, season);
                stmt.setBoolean(3, showHidden);
                page.bind(stmt, 4);
                try (var rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        JsonObject entry = new JsonObject();
                        entry.addProperty("rank", rs.getInt("rnk"));
                        Leaderboard.addIdentity(entry, rs);
                        entry.addProperty("score", rs.getDouble("score"));
                        entry.addProperty("medal", rs.getInt("medal"));
                        leaderboard.add(entry);
                    }
                }
            }
            return page.addTo(response, leaderboard, total);
        } catch (SQLException e) {
            logger.error("Failed to load leaderboard for award={}", awardId, e);
            return null;
        }
    }

    public JsonObject getCrownLeaderboard(String seasonParam, int limit, int offset) {
        return getCrownLeaderboard(seasonParam, limit, offset, false);
    }

    public JsonObject getCrownLeaderboard(String seasonParam, int limit, int offset, boolean showHidden) {
        String season = CurrentSeason.forQuery(dataSource, logger, seasonParam);
        if (season == null) return null;
        var page = new Leaderboard.Page(limit, offset);
        int total = 0;
        JsonArray leaderboard = new JsonArray();
        try (Connection conn = dataSource.getConnection()) {
            try (var stmt = conn.prepareStatement("SELECT COUNT(DISTINCT minecraft_uuid)::int FROM ("
                    + LIST_RANKS + ") ranked_scores WHERE rank <= 3")) {
                stmt.setString(1, season);
                stmt.setBoolean(2, showHidden);
                try (var rs = stmt.executeQuery()) {
                    if (rs.next()) total = rs.getInt(1);
                }
            }
            try (var stmt = conn.prepareStatement(CROWN_PAGE)) {
                stmt.setString(1, season);
                stmt.setBoolean(2, showHidden);
                page.bind(stmt, 3);
                try (var rs = stmt.executeQuery()) {
                    int rank = page.offset();
                    while (rs.next()) {
                        JsonObject entry = new JsonObject();
                        entry.addProperty("rank", ++rank);
                        Leaderboard.addIdentity(entry, rs);
                        addCrown(entry, rs);
                        leaderboard.add(entry);
                    }
                }
            }
        } catch (SQLException e) {
            logger.error("Failed to load crown leaderboard", e);
        }
        return page.addTo(new JsonObject(), leaderboard, total);
    }

    private static void addCrown(JsonObject entry, ResultSet rs) throws SQLException {
        entry.addProperty("gold", rs.getInt("gold"));
        entry.addProperty("silver", rs.getInt("silver"));
        entry.addProperty("bronze", rs.getInt("bronze"));
        entry.addProperty("crown_score", rs.getInt("crown_score"));
    }

    public JsonObject getPlayerAwards(String uuid, String seasonParam) {
        String season = CurrentSeason.forQuery(dataSource, logger, seasonParam);
        if (season == null) return null;
        try (Connection conn = dataSource.getConnection()) {
            JsonObject response = Leaderboard.profile(conn, uuid);
            JsonObject scores = new JsonObject();
            try (var stmt = conn.prepareStatement("SELECT award_id, score, rank FROM ("
                    + PUBLIC_RANKS + ") ranked WHERE minecraft_uuid = ?")) {
                stmt.setString(1, season);
                stmt.setString(2, uuid);
                try (var rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        JsonObject entry = new JsonObject();
                        entry.addProperty("rank", rs.getInt("rank"));
                        entry.addProperty("score", rs.getDouble("score"));
                        scores.add(rs.getString("award_id"), entry);
                    }
                }
            }
            if (scores.size() == 0) return Leaderboard.notFound();
            JsonObject crown = null;
            try (var stmt = conn.prepareStatement(PLAYER_CROWN)) {
                stmt.setString(1, season);
                stmt.setString(2, uuid);
                try (var rs = stmt.executeQuery()) {
                    if (rs.next()) {
                        crown = new JsonObject();
                        crown.addProperty("rank", rs.getInt("rank"));
                        addCrown(crown, rs);
                    }
                }
            }
            response.add("crown", crown);
            response.add("scores", scores);
            return response;
        } catch (SQLException e) {
            logger.error("Failed to load player awards for uuid={}", uuid, e);
            return null;
        }
    }
}
