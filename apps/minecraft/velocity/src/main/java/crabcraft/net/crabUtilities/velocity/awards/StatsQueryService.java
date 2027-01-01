package crabcraft.net.crabUtilities.velocity.awards;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.zaxxer.hikari.HikariDataSource;
import crabcraft.net.crabUtilities.velocity.api.Leaderboard;
import crabcraft.net.crabUtilities.velocity.db.CurrentSeason;
import org.slf4j.Logger;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

public final class StatsQueryService {

    private static final List<String> COUNTS = List.of(
            "play_time_seconds", "mob_kills", "player_kills", "deaths", "damage_dealt", "damage_taken",
            "total_blocks_mined", "total_blocks_placed", "total_items_crafted", "total_items_broken",
            "jumps", "animals_bred", "fish_caught", "villagers_traded", "enchantments", "times_slept");
    private static final List<String> DISTANCES = List.of(
            "walk_distance_m", "sprint_distance_m", "swim_distance_m", "fly_distance_m", "boat_distance_m",
            "elytra_distance_m", "horse_distance_m", "climb_distance_m", "fall_distance_m", "total_distance_m");
    private static final List<String> FAVORITES = List.of(
            "top_block_mined", "top_mob_killed", "top_item_crafted", "top_item_used", "top_death_cause");

    private final HikariDataSource dataSource;
    private final Logger logger;

    public StatsQueryService(HikariDataSource dataSource, Logger logger) {
        this.dataSource = dataSource;
        this.logger = logger;
    }

    public JsonObject getPlayerStats(String uuid, String seasonParam) {
        String season = CurrentSeason.forQuery(dataSource, logger, seasonParam);
        if (season == null) return null;

        try (Connection conn = dataSource.getConnection()) {
            var response = Leaderboard.profile(conn, uuid);
            try (PreparedStatement stmt = conn.prepareStatement(
                    "SELECT * FROM player_season_stats WHERE minecraft_uuid = ? AND season = ? LIMIT 1")) {
                stmt.setString(1, uuid);
                stmt.setString(2, season);
                try (ResultSet rs = stmt.executeQuery()) {
                    if (!rs.next()) return Leaderboard.notFound();
                    var stats = new JsonObject();
                    for (String field : COUNTS) stats.addProperty(field, rs.getInt(field));
                    for (String field : DISTANCES) stats.addProperty(field, rs.getDouble(field));
                    for (String field : FAVORITES) stats.addProperty(field, rs.getString(field));
                    int computedAt = rs.getInt("computed_at");
                    stats.addProperty("computed_at", rs.wasNull() ? null : computedAt);
                    response.addProperty("season", season);
                    response.add("stats", stats);
                    return response;
                }
            }
        } catch (SQLException e) {
            logger.error("Failed to load player stats for uuid={}", uuid, e);
            return null;
        }
    }

    public JsonArray getPlayerSeasons(String uuid) {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement stmt = conn.prepareStatement(
                 "SELECT s.id, s.name FROM player_season_stats pss "
                 + "JOIN seasons s ON pss.season = s.id "
                 + "WHERE pss.minecraft_uuid = ? "
                 + "ORDER BY s.created_at DESC")) {
            stmt.setString(1, uuid);
            try (ResultSet rs = stmt.executeQuery()) {
                JsonArray seasons = new JsonArray();
                while (rs.next()) {
                    JsonObject season = new JsonObject();
                    season.addProperty("id", rs.getString("id"));
                    season.addProperty("name", rs.getString("name"));
                    seasons.add(season);
                }
                return seasons;
            }
        } catch (SQLException e) {
            logger.error("Failed to load player seasons for uuid={}", uuid, e);
            return null;
        }
    }
}
