package crabcraft.net.crabUtilities.velocity.db;

import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Keeps web-tool tables in lockstep with {@code packages/db/src/schema.ts}.
 * Either runtime can initialise the shared season and website tables.
 */
public final class WebToolSchema {

    private static final String CREATE_SEASONS_SQL = """
            CREATE TABLE IF NOT EXISTS seasons (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                start_date TEXT,
                end_date TEXT,
                discord_role_id TEXT,
                is_current BOOLEAN NOT NULL DEFAULT FALSE,
                activated_at BIGINT,
                created_at INTEGER NOT NULL
            )
            """;

    private static final String CREATE_SEASON_GALLERY_CHANNELS_SQL = """
            CREATE TABLE IF NOT EXISTS season_gallery_channels (
                channel_id TEXT PRIMARY KEY,
                season_id TEXT NOT NULL,
                CONSTRAINT season_gallery_channels_season_id_seasons_id_fk
                    FOREIGN KEY (season_id) REFERENCES seasons(id)
            )
            """;

    private static final String CREATE_DISCORD_ACCESS_SQL = """
            CREATE TABLE IF NOT EXISTS discord_access (
                guild_id TEXT PRIMARY KEY,
                admin_role_id TEXT,
                moderator_role_id TEXT,
                game_master_role_id TEXT
            )
            """;

    // A null monthly bounty inherits the last explicit value, including zero.
    private static final String CREATE_HEADHUNTERS_SCORES_SQL = """
            CREATE TABLE IF NOT EXISTS headhunters_scores (
                season TEXT NOT NULL,
                minecraft_uuid TEXT NOT NULL,
                month TEXT NOT NULL,
                hunter_points INTEGER NOT NULL DEFAULT 0,
                bounty_points INTEGER,
                CONSTRAINT headhunters_scores_pkey PRIMARY KEY (season, minecraft_uuid, month),
                CONSTRAINT headhunters_scores_hunter_points_check CHECK (hunter_points >= 0),
                CONSTRAINT headhunters_scores_bounty_points_check CHECK (bounty_points >= 0)
            )
            """;

    private static final String CREATE_BLOCK_GRADIENT_SHARES_SQL = """
            CREATE TABLE IF NOT EXISTS block_gradient_shares (
                id TEXT PRIMARY KEY,
                version INTEGER NOT NULL DEFAULT 1,
                state JSONB NOT NULL,
                created_at INTEGER NOT NULL
            )
            """;

    private WebToolSchema() {
    }

    public static void ensure(HikariDataSource dataSource, Logger logger) {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(CREATE_SEASONS_SQL);
            statement.execute("ALTER TABLE seasons ADD COLUMN IF NOT EXISTS discord_role_id TEXT");
            statement.execute("ALTER TABLE seasons ADD COLUMN IF NOT EXISTS activated_at BIGINT");
            statement.execute("CREATE UNIQUE INDEX IF NOT EXISTS seasons_one_current ON seasons (is_current) WHERE is_current");
            statement.execute(CREATE_SEASON_GALLERY_CHANNELS_SQL);
            statement.execute(CREATE_DISCORD_ACCESS_SQL);
            statement.execute(CREATE_BLOCK_GRADIENT_SHARES_SQL);
            statement.execute(CREATE_HEADHUNTERS_SCORES_SQL);
            statement.execute("ALTER TABLE headhunters_scores ALTER COLUMN bounty_points DROP NOT NULL, ALTER COLUMN bounty_points DROP DEFAULT");
        } catch (SQLException exception) {
            logger.error("Failed to ensure web-tool database schema", exception);
        }
    }
}
