package crabcraft.net.crabUtilities.velocity.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/** Shared profile, pagination and redaction rules for public leaderboard endpoints. */
public final class Leaderboard {
    private Leaderboard() {}

    public static final String PUBLIC_PLAYER = """
            (eligible_player.awards_excluded = false AND eligible_player.last_mc_login_at >=
                EXTRACT(EPOCH FROM NOW())::INTEGER - 2592000)
            """;
    public static final String VISIBILITY = "(? OR " + PUBLIC_PLAYER + ")";

    public record Page(int limit, int offset) {
        public Page {
            if (limit <= 0 || limit > 100) limit = 100;
            offset = Math.max(0, offset);
        }

        public void bind(PreparedStatement statement, int start) throws SQLException {
            statement.setInt(start, limit);
            statement.setInt(start + 1, offset);
        }

        public JsonObject addTo(JsonObject response, JsonArray rows, int total) {
            response.add("leaderboard", rows);
            response.addProperty("total", total);
            response.addProperty("offset", offset);
            response.addProperty("limit", limit);
            return response;
        }
    }

    public static JsonObject notFound() {
        var result = new JsonObject();
        result.addProperty("notFound", true);
        return result;
    }

    public static JsonObject profile(Connection connection, String uuid) throws SQLException {
        var result = new JsonObject();
        result.addProperty("uuid", uuid);
        try (var stmt = connection.prepareStatement("SELECT minecraft_username FROM players WHERE minecraft_uuid = ? LIMIT 1")) {
            stmt.setString(1, uuid);
            try (var rows = stmt.executeQuery()) {
                result.addProperty("username", rows.next() ? rows.getString("minecraft_username") : null);
            }
        }
        return result;
    }

    public static void addIdentity(JsonObject entry, ResultSet row) throws SQLException {
        boolean hidden = row.getBoolean("hidden");
        entry.addProperty("hidden", hidden);
        entry.addProperty("uuid", hidden ? null : row.getString("minecraft_uuid"));
        entry.addProperty("username", hidden ? "Hidden player" : row.getString("minecraft_username"));
        entry.addProperty("nickname", hidden ? null : row.getString("nickname"));
    }
}
