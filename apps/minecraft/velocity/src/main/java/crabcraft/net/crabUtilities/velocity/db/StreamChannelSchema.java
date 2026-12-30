package crabcraft.net.crabUtilities.velocity.db;

import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/** Keeps the bot's stream registrations in sync with packages/db/src/schema.ts. */
public final class StreamChannelSchema {

    private StreamChannelSchema() {
    }

    public static void ensure(HikariDataSource dataSource, Logger logger) {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS stream_channels (
                        id SERIAL PRIMARY KEY,
                        platform TEXT NOT NULL,
                        channel_id TEXT NOT NULL,
                        discord_user_id TEXT NOT NULL,
                        display_name TEXT,
                        twitch_user_id TEXT,
                        twitch_missing_since BIGINT
                    )
                    """);
            statement.execute("""
                    ALTER TABLE stream_channels
                        ADD COLUMN IF NOT EXISTS twitch_user_id TEXT,
                        ADD COLUMN IF NOT EXISTS twitch_missing_since BIGINT
                    """);
            statement.execute("""
                    CREATE UNIQUE INDEX IF NOT EXISTS sc_platform_channel_unique
                        ON stream_channels (platform, channel_id)
                    """);
        } catch (SQLException exception) {
            logger.error("Failed to ensure stream channel schema", exception);
        }
    }
}
