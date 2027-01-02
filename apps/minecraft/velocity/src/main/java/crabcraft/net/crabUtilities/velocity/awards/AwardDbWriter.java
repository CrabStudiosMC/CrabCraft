package crabcraft.net.crabUtilities.velocity.awards;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zaxxer.hikari.HikariDataSource;
import crabcraft.net.crabUtilities.awards.EatingAwardSnapshot;
import org.slf4j.Logger;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;
import java.util.TreeMap;

/** Persists award scores and medal rankings to Postgres. */
public final class AwardDbWriter {

    // The bot takes the same exclusive lock. Imports can overlap for different players,
    // but a medal refresh must see committed scores and never race another refresh.
    private static final String LOCK_MEDALS = "SELECT pg_advisory_xact_lock(hashtext('crabcraft:award-medals'))";
    private static final String LOCK_PLAYER = """
        SELECT pg_advisory_xact_lock_shared(hashtext('crabcraft:award-medals')),
               pg_advisory_xact_lock(hashtextextended('crabcraft:award-scores:' || ?, 0))
        """;

    // A legacy eating score of zero anchors the first checkpoint. Other confirmed
    // zeros need no row, and omitted metrics must leave their last score intact.
    private static final String MERGE_SCORES = """
        MERGE INTO player_award_scores saved
        USING (
            SELECT ?::text AS minecraft_uuid, ?::text AS season, key AS award_id,
                   value::real AS score, starts_with(key, 'eat_') AS eating
            FROM jsonb_each_text(?::jsonb)
            ORDER BY key
        ) incoming
        ON saved.minecraft_uuid = incoming.minecraft_uuid
           AND saved.season = incoming.season AND saved.award_id = incoming.award_id
        WHEN MATCHED AND saved.eating_progress IS NULL
             AND incoming.score = 0 AND NOT incoming.eating THEN DELETE
        WHEN MATCHED AND saved.eating_progress IS NULL
             AND saved.score IS DISTINCT FROM incoming.score THEN
            UPDATE SET score = incoming.score, computed_at = EXTRACT(EPOCH FROM NOW())::INTEGER
        WHEN NOT MATCHED AND (incoming.score <> 0 OR incoming.eating) THEN
            INSERT (minecraft_uuid, season, award_id, score, medal, computed_at)
            VALUES (incoming.minecraft_uuid, incoming.season, incoming.award_id,
                    incoming.score, 0, EXTRACT(EPOCH FROM NOW())::INTEGER)
        """;

    private static final String RECOMPUTE_MEDALS = """
        WITH ranked AS (
            SELECT
                scores.id,
                RANK() OVER (
                    PARTITION BY scores.season, scores.award_id ORDER BY scores.score DESC
                ) AS rnk
            FROM player_award_scores scores
            WHERE scores.score > 0 %1$s
              AND NOT EXISTS (
                  SELECT 1 FROM player_alts alt
                  WHERE alt.minecraft_uuid = scores.minecraft_uuid
              )
              AND EXISTS (
                  SELECT 1 FROM players eligible_player
                  WHERE eligible_player.minecraft_uuid = scores.minecraft_uuid
                    AND eligible_player.is_discord_member = true
                    AND eligible_player.awards_excluded = false
                    AND eligible_player.last_mc_login_at >=
                        EXTRACT(EPOCH FROM NOW())::INTEGER - 2592000
              )
        ), winners AS (
            SELECT id, rnk::int AS medal FROM ranked WHERE rnk <= 3
        ), previous AS (
            SELECT scores.id, scores.medal FROM player_award_scores scores WHERE scores.medal <> 0 %1$s
        ), changes AS (
            SELECT id, COALESCE(winners.medal, 0) AS medal
            FROM winners FULL JOIN previous USING (id)
            WHERE winners.medal IS DISTINCT FROM previous.medal
        )
        UPDATE player_award_scores scores
        SET medal = changes.medal
        FROM changes
        WHERE scores.id = changes.id
        """;

    private final HikariDataSource dataSource;
    private final Logger logger;

    public AwardDbWriter(HikariDataSource dataSource, Logger logger) {
        this.dataSource = dataSource;
        this.logger = logger;
    }

    /**
     * Writes one player's scores without refreshing season-wide medals.
     * Callers that process many players should batch/debounce
     * {@link #recomputeMedals(String)} instead of running it once per player.
     */
    public void writeScoresForPlayer(String uuid, String season, Map<String, Double> scores) {
        writeScoresForPlayer(uuid, season, scores, Map.of());
    }

    public void writeScoresForPlayer(String uuid, String season, Map<String, Double> scores,
                                     Map<String, EatingAwardSnapshot> eating) {
        JsonObject ordinaryScores = new JsonObject();
        if (scores != null) {
            scores.forEach((award, score) -> {
                if (score != null && Double.isFinite(score) && !eating.containsKey(award)) {
                    ordinaryScores.addProperty(award, score);
                }
            });
        }
        if (ordinaryScores.isEmpty() && eating.isEmpty()) return;
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement lock = conn.prepareStatement(LOCK_PLAYER)) {
                    lock.setString(1, uuid);
                    lock.execute();
                }
                if (!ordinaryScores.isEmpty()) {
                    try (PreparedStatement stmt = conn.prepareStatement(MERGE_SCORES)) {
                        stmt.setString(1, uuid);
                        stmt.setString(2, season);
                        stmt.setString(3, ordinaryScores.toString());
                        stmt.executeUpdate();
                    }
                }
                for (var entry : new TreeMap<>(eating).entrySet()) {
                    writeEatingScore(conn, uuid, season, entry.getKey(), entry.getValue());
                }
                conn.commit();
            } catch (SQLException | RuntimeException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        } catch (SQLException e) {
            logger.error("Failed to write award scores for uuid={}", uuid, e);
        }
    }

    private void writeEatingScore(Connection conn, String uuid, String season, String award,
                                  EatingAwardSnapshot incoming) throws SQLException {
        boolean inserted;
        try (PreparedStatement stmt = conn.prepareStatement("""
                INSERT INTO player_award_scores (minecraft_uuid, season, award_id, score, medal, computed_at)
                VALUES (?, ?, ?, 0, 0, EXTRACT(EPOCH FROM NOW())::INTEGER)
                ON CONFLICT (minecraft_uuid, season, award_id) DO NOTHING
                """)) {
            stmt.setString(1, uuid);
            stmt.setString(2, season);
            stmt.setString(3, award);
            inserted = stmt.executeUpdate() == 1;
        }
        // Lock the score and checkpoint together: two workers can receive the same player at once.
        try (PreparedStatement stmt = conn.prepareStatement("""
                SELECT score, eating_progress FROM player_award_scores
                WHERE minecraft_uuid = ? AND season = ? AND award_id = ? FOR UPDATE
                """)) {
            stmt.setString(1, uuid);
            stmt.setString(2, season);
            stmt.setString(3, award);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) throw new SQLException("Eating-award row disappeared");
                String saved = rs.getString("eating_progress");
                var checkpoint = saved == null ? null : JsonParser.parseString(saved).getAsJsonObject();
                EatingAwardSnapshot previous = checkpoint == null ? null : EatingAwardSnapshot.fromJson(checkpoint);
                // REAL is a leaderboard projection, not an exact accumulator. Retain every meal in JSONB.
                BigDecimal accumulatedScore = checkpoint != null && checkpoint.has("accumulatedScore")
                        ? checkpoint.get("accumulatedScore").getAsBigDecimal()
                        : (inserted ? null : rs.getBigDecimal("score"));
                BigDecimal score = EatingAwardScore.advance(accumulatedScore, previous, incoming);
                if (score == null) return;
                var nextCheckpoint = incoming.toJson();
                nextCheckpoint.addProperty("accumulatedScore", score);
                try (PreparedStatement update = conn.prepareStatement("""
                        UPDATE player_award_scores SET score = ?, eating_progress = ?::jsonb,
                            computed_at = EXTRACT(EPOCH FROM NOW())::INTEGER
                        WHERE minecraft_uuid = ? AND season = ? AND award_id = ?
                        """)) {
                    update.setBigDecimal(1, score);
                    update.setString(2, nextCheckpoint.toString());
                    update.setString(3, uuid);
                    update.setString(4, season);
                    update.setString(5, award);
                    update.executeUpdate();
                }
            }
        }
    }

    /** Reassign every season after a previously inactive player logs in. */
    public void recomputeAllMedals() {
        recomputeMedals(null);
    }

    public void recomputeMedals(String season) {
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                // Take the lock in a separate statement so ranking gets a fresh snapshot.
                try (PreparedStatement lock = conn.prepareStatement(LOCK_MEDALS)) {
                    lock.execute();
                }
                String filter = season == null ? "" : "AND scores.season = ?";
                try (PreparedStatement stmt = conn.prepareStatement(RECOMPUTE_MEDALS.formatted(filter))) {
                    if (season != null) {
                        stmt.setString(1, season);
                        stmt.setString(2, season);
                    }
                    stmt.executeUpdate();
                }
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        } catch (SQLException e) {
            logger.error("Failed to recompute award medals for season={}", season == null ? "all" : season, e);
        }
    }
}
