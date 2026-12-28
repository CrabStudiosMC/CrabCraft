package crabcraft.net.crabUtilities.velocity.db;

final class LeaderboardEligibilityRegressionTest {

    public static void main(String[] args) {
        long now = 5_000_000L;
        check(PostgresStatsWriter.isInactiveForLeaderboard(null, now),
                "a player with no recorded login should be inactive");
        check(PostgresStatsWriter.isInactiveForLeaderboard(now - 2_592_001L, now),
                "a player beyond 30 days should be inactive");
        check(!PostgresStatsWriter.isInactiveForLeaderboard(now - 2_592_000L, now),
                "a player exactly on the 30-day boundary should remain active");
        check(!PostgresStatsWriter.isInactiveForLeaderboard(now, now),
                "a player who just logged in should be active");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
