-- Run once after deploying the updated proxy, backends and website.
-- Clear the old cache separately in Redis with `UNLINK crabutilities:streaks`.
DROP TABLE IF EXISTS player_login_streak_progress, player_login_streaks;
