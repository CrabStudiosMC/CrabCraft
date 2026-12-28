package crabcraft.net.crabUtilities.velocity.db;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import crabcraft.net.crabUtilities.velocity.moderation.Punishment;

import javax.sql.DataSource;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

public final class PunishmentRepository {
    public static final int RECENT_LIMIT = 50;

    // Snapshot the verified links in the same statement as the ban. Unlinking
    // later cannot change its scope, including after a proxy restart.
    private static final String LINKS = """
            WITH links AS NOT MATERIALIZED (
                SELECT discord_id, lower(replace(minecraft_uuid, '-', '')) AS uuid FROM players
                UNION ALL
                SELECT discord_id, lower(replace(minecraft_uuid, '-', '')) FROM player_alts
            )
            """;
    private static final String BAN_GROUP = """
            ARRAY(
                SELECT target.minecraft_uuid
                UNION
                SELECT peer.uuid::uuid::text FROM links peer
                WHERE peer.uuid ~ '^[0-9a-f]{32}$' AND peer.discord_id IN (
                    SELECT discord_id FROM links WHERE uuid = replace(target.minecraft_uuid, '-', '')
                )
            )
            """;

    // PostgreSQL delivers the notification on commit. The bot rechecks the account
    // and its alts, so a change to one punishment cannot clear another one's role.
    private static final String RETURNING = """
            RETURNING *, CASE WHEN type IN ('ban', 'mute')
                THEN ARRAY(SELECT pg_notify('crabcraft_punishments', member)::text
                           FROM unnest(coalesce(ban_uuids, ARRAY[minecraft_uuid])) AS member) END
            """;
    private final DataSource dataSource;

    public PunishmentRepository(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public void initialise(Consumer<Punishment> load, Consumer<Punishment> recent) throws SQLException {
        try (var conn = dataSource.getConnection(); var stmt = conn.createStatement()) {
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS punishments (
                        id SERIAL PRIMARY KEY,
                        minecraft_uuid TEXT NOT NULL,
                        minecraft_username TEXT NOT NULL,
                        type TEXT NOT NULL,
                        reason TEXT NOT NULL,
                        staff TEXT NOT NULL,
                        created_at BIGINT NOT NULL,
                        expires_at BIGINT,
                        ip_address TEXT,
                        pending_warning BOOLEAN NOT NULL DEFAULT FALSE,
                        removed_by TEXT,
                        removed_at BIGINT,
                        removal_reason TEXT,
                        CONSTRAINT punishments_type_check CHECK (type IN ('ban','mute','warning','kick'))
                    );
                    ALTER TABLE punishments ADD COLUMN IF NOT EXISTS ban_uuids TEXT[];
                    CREATE INDEX IF NOT EXISTS punishments_ban_uuids_idx ON punishments USING gin (ban_uuids);
                    CREATE INDEX IF NOT EXISTS punishments_history_idx ON punishments (minecraft_uuid, created_at, id);
                    CREATE INDEX IF NOT EXISTS punishments_active_idx ON punishments (expires_at, minecraft_uuid)
                        WHERE removed_at IS NULL AND type IN ('ban','mute');
                    CREATE TABLE IF NOT EXISTS mc_login_history (
                        minecraft_uuid TEXT PRIMARY KEY,
                        minecraft_username TEXT,
                        last_ip TEXT,
                        first_seen_at INTEGER NOT NULL,
                        last_seen_at INTEGER NOT NULL
                    );
                    ALTER TABLE mc_login_history ADD COLUMN IF NOT EXISTS minecraft_username TEXT,
                        ADD COLUMN IF NOT EXISTS last_ip TEXT;
                    CREATE INDEX IF NOT EXISTS mc_login_username_idx ON mc_login_history (lower(minecraft_username));
                    CREATE INDEX IF NOT EXISTS players_uuid_key_idx ON players (lower(replace(minecraft_uuid, '-', '')));
                    CREATE INDEX IF NOT EXISTS palt_uuid_key_idx ON player_alts (lower(replace(minecraft_uuid, '-', '')));
                    """);
            // Existing active bans, including manual imports, get one snapshot.
            stmt.executeUpdate(LINKS + "UPDATE punishments target SET ban_uuids = " + BAN_GROUP + """
                    WHERE type = 'ban' AND ban_uuids IS NULL AND removed_at IS NULL
                      AND (expires_at IS NULL OR expires_at > floor(extract(epoch FROM now()))::bigint)
                    """);
            try (var rs = stmt.executeQuery("""
                    SELECT * FROM punishments WHERE removed_at IS NULL AND type IN ('ban','mute')
                    AND (expires_at IS NULL OR expires_at > floor(extract(epoch FROM now()))::bigint)
                    """)) {
                while (rs.next()) load.accept(read(rs));
            }
            // Seed offline suggestions once, never on a tab request.
            try (var rs = stmt.executeQuery("SELECT * FROM punishments ORDER BY id DESC LIMIT " + RECENT_LIMIT)) {
                while (rs.next()) recent.accept(read(rs));
            }
        }
    }

    public record Target(UUID uuid, String name, String address) {}
    public enum Lookup { OFFLINE_MODE, UNDO, HISTORY }

    // Never use a previous name holder's address or account links.
    public Target knownAccount(Target profile) throws SQLException {
        String sql = """
                SELECT last_ip FROM mc_login_history WHERE minecraft_uuid = ?
                UNION ALL
                SELECT NULL FROM players WHERE lower(replace(minecraft_uuid, '-', '')) = ?
                UNION ALL
                SELECT NULL FROM player_alts WHERE lower(replace(minecraft_uuid, '-', '')) = ?
                ORDER BY last_ip NULLS LAST LIMIT 1
                """;
        try (var conn = dataSource.getConnection(); var stmt = conn.prepareStatement(sql)) {
            String uuid = profile.uuid().toString();
            stmt.setString(1, uuid);
            stmt.setString(2, uuid.replace("-", ""));
            stmt.setString(3, uuid.replace("-", ""));
            try (var rs = stmt.executeQuery()) {
                return rs.next() ? new Target(profile.uuid(), profile.name(), rs.getString(1)) : null;
            }
        }
    }

    public Target lookup(String name, Lookup purpose) throws SQLException {
        // Legacy links and imported punishments can predate the first recorded username.
        String sql = """
                SELECT minecraft_uuid::uuid, minecraft_username, last_ip FROM mc_login_history
                    WHERE lower(minecraft_username) = lower(?) ORDER BY last_seen_at DESC LIMIT 1
                """;
        try (var conn = dataSource.getConnection(); var stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, name);
            try (var rs = stmt.executeQuery()) {
                if (rs.next()) return new Target(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3));
            }
            // Never issue a new punishment solely from a historical name. A
            // migrated punishment can still be undone before the first login.
            try (var fallback = conn.prepareStatement("""
                    SELECT DISTINCT candidate.uuid FROM (
                        SELECT minecraft_uuid::uuid AS uuid FROM players
                            WHERE lower(minecraft_username) = lower(?) AND minecraft_uuid IS NOT NULL
                        UNION ALL SELECT minecraft_uuid::uuid FROM player_alts
                            WHERE lower(minecraft_username) = lower(?)
                        UNION ALL SELECT minecraft_uuid::uuid FROM punishments
                            WHERE ? AND lower(minecraft_username) = lower(?)
                                AND (? OR (removed_at IS NULL AND type <> 'kick'
                                    AND (expires_at IS NULL OR expires_at > extract(epoch FROM now()))))
                    ) candidate
                    WHERE NOT EXISTS (
                        SELECT FROM mc_login_history h WHERE h.minecraft_uuid = candidate.uuid::text
                            AND h.minecraft_username IS NOT NULL
                    ) LIMIT 2
                    """)) {
                fallback.setString(1, name);
                fallback.setString(2, name);
                fallback.setBoolean(3, purpose != Lookup.OFFLINE_MODE);
                fallback.setString(4, name);
                fallback.setBoolean(5, purpose == Lookup.HISTORY);
                try (var rs = fallback.executeQuery()) {
                    if (!rs.next()) return null;
                    var uuid = rs.getObject(1, UUID.class);
                    if (rs.next()) throw new IllegalArgumentException("Multiple accounts match this name.");
                    return new Target(uuid, name, null);
                }
            }
        }
    }

    public List<Punishment> history(UUID uuid, int offset, int limit) throws SQLException {
        String sql = """
                SELECT * FROM punishments WHERE minecraft_uuid = ? OR ban_uuids @> ARRAY[?]::text[]
                ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?
                """;
        try (var conn = dataSource.getConnection(); var stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, uuid.toString());
            stmt.setString(2, uuid.toString());
            stmt.setInt(3, limit);
            stmt.setInt(4, offset);
            var entries = new ArrayList<Punishment>();
            try (var rs = stmt.executeQuery()) {
                while (rs.next()) entries.add(read(rs));
            }
            return entries;
        }
    }

    public Punishment issue(Target target, String type, String reason, String actor, Long duration,
                            boolean ipBan, boolean pendingWarning) throws SQLException {
        String sql = LINKS + """
                INSERT INTO punishments (minecraft_uuid, minecraft_username, type, reason, staff,
                    created_at, expires_at, ip_address, pending_warning, ban_uuids)
                SELECT target.*, CASE WHEN target.type = 'ban' THEN
                """ + BAN_GROUP + """
                END FROM (VALUES (?::text, ?, ?::text, ?, ?, ?, ?::bigint, ?, ?))
                    AS target(minecraft_uuid, username, type, reason, staff, created, expires, ip, pending)
                """ + RETURNING;
        try (var conn = dataSource.getConnection(); var stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, target.uuid().toString());
            stmt.setString(2, target.name());
            stmt.setString(3, type);
            stmt.setString(4, reason);
            stmt.setString(5, actor);
            long now = Instant.now().getEpochSecond();
            stmt.setLong(6, now);
            stmt.setObject(7, duration == null ? null : now + duration);
            stmt.setString(8, ipBan ? target.address() : null);
            stmt.setBoolean(9, pendingWarning);
            return one(stmt);
        }
    }

    public Punishment remove(UUID uuid, String type, boolean ipBan, String actor, String reason) throws SQLException {
        String sql = """
                UPDATE punishments SET removed_by = ?, removed_at = ?, removal_reason = ?, pending_warning = false
                WHERE id = (
                    SELECT id FROM punishments WHERE (minecraft_uuid = ? OR ban_uuids @> ARRAY[?]::text[]) AND type = ?
                        AND (ip_address IS NOT NULL) = ? AND removed_at IS NULL
                        AND (expires_at IS NULL OR expires_at > ?)
                    ORDER BY created_at DESC, id DESC LIMIT 1
                ) AND removed_at IS NULL
                """ + RETURNING;
        try (var conn = dataSource.getConnection(); var stmt = conn.prepareStatement(sql)) {
            long now = Instant.now().getEpochSecond();
            stmt.setString(1, actor);
            stmt.setLong(2, now);
            stmt.setString(3, reason);
            stmt.setString(4, uuid.toString());
            stmt.setString(5, uuid.toString());
            stmt.setString(6, type);
            stmt.setBoolean(7, ipBan);
            stmt.setLong(8, now);
            return one(stmt);
        }
    }

    public Punishment remove(Punishment original, String actor, String reason) throws SQLException {
        String sql = """
                UPDATE punishments SET removed_by = ?, removed_at = ?, removal_reason = ?, pending_warning = false
                WHERE id = ? AND removed_at IS NULL AND reason = ? AND expires_at IS NOT DISTINCT FROM ?::bigint
                    AND type <> 'kick' AND (expires_at IS NULL OR expires_at > ?)
                """ + RETURNING;
        try (var conn = dataSource.getConnection(); var stmt = conn.prepareStatement(sql)) {
            long now = Instant.now().getEpochSecond();
            stmt.setString(1, actor);
            stmt.setLong(2, now);
            stmt.setString(3, reason);
            stmt.setInt(4, original.id());
            stmt.setString(5, original.reason());
            stmt.setObject(6, original.expiresAt());
            stmt.setLong(7, now);
            return one(stmt);
        }
    }

    public Punishment find(int id) throws SQLException {
        try (var conn = dataSource.getConnection();
             var stmt = conn.prepareStatement("SELECT * FROM punishments WHERE id = ?")) {
            stmt.setInt(1, id);
            return one(stmt);
        }
    }

    // Compare the fields shown in the dialogue in the same statement as the
    // update, so a stale form cannot overwrite a later edit or undo.
    public Punishment edit(Punishment original, String reason, Long expiresAt) throws SQLException {
        String sql = """
                UPDATE punishments SET reason = ?, expires_at = ?
                WHERE id = ? AND removed_at IS NULL AND reason = ?
                    AND expires_at IS NOT DISTINCT FROM ?::bigint
                """ + RETURNING;
        try (var conn = dataSource.getConnection(); var stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, reason);
            stmt.setObject(2, expiresAt);
            stmt.setInt(3, original.id());
            stmt.setString(4, original.reason());
            stmt.setObject(5, original.expiresAt());
            return one(stmt);
        }
    }

    public void deliverWarnings(UUID uuid, Consumer<Punishment> send) throws SQLException {
        String sql = """
                UPDATE punishments SET pending_warning = false WHERE minecraft_uuid = ?
                    AND pending_warning AND removed_at IS NULL RETURNING *
                """;
        try (var conn = dataSource.getConnection(); var stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, uuid.toString());
            try (var rs = stmt.executeQuery()) {
                while (rs.next()) send.accept(read(rs));
            }
        }
    }

    public JsonObject getInfractionsJson(String uuid, int limit) throws SQLException {
        String sql = """
                SELECT id, type, reason, staff, created_at, expires_at, removed_by, removed_at
                FROM punishments WHERE minecraft_uuid = ? OR ban_uuids @> ARRAY[?]::text[]
                ORDER BY created_at DESC, id DESC LIMIT ?
                """;
        JsonArray entries = new JsonArray();
        try (var conn = dataSource.getConnection(); var stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, uuid);
            stmt.setString(2, uuid);
            stmt.setInt(3, limit);
            try (var rs = stmt.executeQuery()) {
                while (rs.next()) {
                    var row = new JsonObject();
                    Long expires = rs.getObject("expires_at", Long.class);
                    Long removed = rs.getObject("removed_at", Long.class);
                    row.addProperty("id", rs.getInt("id"));
                    row.addProperty("type", rs.getString("type"));
                    row.addProperty("reason", rs.getString("reason"));
                    row.addProperty("staff", rs.getString("staff"));
                    row.addProperty("created_at", rs.getLong("created_at"));
                    row.addProperty("expires_at", expires);
                    row.addProperty("active", removed == null && !rs.getString("type").equals("kick")
                            && (expires == null || expires > Instant.now().getEpochSecond()));
                    row.addProperty("removed", removed != null);
                    row.addProperty("removed_by", rs.getString("removed_by"));
                    row.addProperty("removed_at", removed);
                    entries.add(row);
                }
            }
        }
        var result = new JsonObject();
        result.addProperty("uuid", uuid);
        result.addProperty("count", entries.size());
        result.add("infractions", entries);
        return result;
    }

    private static Punishment one(PreparedStatement stmt) throws SQLException {
        try (var rs = stmt.executeQuery()) {
            return rs.next() ? read(rs) : null;
        }
    }

    private static Punishment read(ResultSet rs) throws SQLException {
        var group = rs.getArray("ban_uuids");
        List<UUID> members = group == null ? List.of()
                : Arrays.stream((String[]) group.getArray()).map(UUID::fromString).toList();
        return new Punishment(rs.getInt("id"), UUID.fromString(rs.getString("minecraft_uuid")),
                rs.getString("minecraft_username"), rs.getString("type"), rs.getString("reason"),
                rs.getString("staff"), rs.getLong("created_at"), rs.getObject("expires_at", Long.class),
                rs.getString("ip_address"), rs.getString("removed_by"), rs.getObject("removed_at", Long.class),
                rs.getString("removal_reason"), members);
    }
}
