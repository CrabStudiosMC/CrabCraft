package crabcraft.net.crabUtilities.velocity.db;

import org.slf4j.Logger;

import javax.sql.DataSource;
import java.sql.SQLException;

/** Read the admin selection afresh for each request or player snapshot. */
public record CurrentSeason(String id, Long activatedAt) {

    // The existing season has no activation time on upgrade. Later switches require a fresh scan.
    public boolean acceptsScan(Long startedAt) {
        return activatedAt == null || (startedAt != null && startedAt >= activatedAt);
    }

    public static CurrentSeason load(DataSource dataSource, Logger logger) {
        try (var conn = dataSource.getConnection();
             var stmt = conn.prepareStatement("SELECT id, activated_at FROM seasons WHERE is_current LIMIT 2");
             var rows = stmt.executeQuery()) {
            if (!rows.next()) return null;
            var current = new CurrentSeason(rows.getString("id"), rows.getObject("activated_at", Long.class));
            if (rows.next() || current.id().isBlank()) {
                logger.error("Expected one valid current season");
                return null;
            }
            return current;
        } catch (SQLException e) {
            logger.error("Failed to resolve current season", e);
            return null;
        }
    }

    public static String forQuery(DataSource dataSource, Logger logger, String requested) {
        if (requested != null && !requested.isBlank()) return requested;
        CurrentSeason current = load(dataSource, logger);
        return current == null ? null : current.id();
    }
}
