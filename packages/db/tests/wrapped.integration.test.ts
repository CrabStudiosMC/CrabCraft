import { expect, test } from "bun:test";
import { drizzle } from "drizzle-orm/postgres-js";
import postgres from "postgres";
import { getWrappedComparison } from "../src/queries/web";
import * as schema from "../src/schema";

const url = process.env.CRABCRAFT_TEST_DATABASE_URL;

test.skipIf(!url)("Wrapped ranks ties once and cannot rank a newer self above the displayed player", async () => {
  const client = postgres(url!, { max: 1, connection: { search_path: "pg_temp" } });
  const db = drizzle(client, { schema });
  try {
    await client`CREATE TEMP TABLE player_season_stats (
      season text, minecraft_uuid text, play_time_seconds int, total_blocks_mined int,
      mob_kills int, total_distance_m real, deaths int, total_items_crafted int
    )`;
    await client`INSERT INTO player_season_stats VALUES
      ('8','self', 200, 5, 1, 20.5, 2, 8),
      ('8','peer', 100, 5, 2, 20.5, 2, 7),
      ('8','other',150, 6, 0, 21.1, 3, 9),
      ('7','old', 1000, 9, 9, 99.9, 5, 99)`;
    const { averages, ranks } = await getWrappedComparison({
      season: "8", minecraft_uuid: "self", play_time_seconds: 100, total_blocks_mined: 5,
      mob_kills: 1, total_distance_m: 20.5, deaths: 2, total_items_crafted: 8,
    }, db);
    expect(averages.player_count).toBe(3);
    expect(averages.avg_play_time).toBe(150);
    expect(ranks).toEqual({
      play_time_seconds: 2, total_blocks_mined: 2, mob_kills: 2,
      total_distance_m: 2, deaths: 2, total_items_crafted: 2,
    });
  } finally {
    await client.end();
  }
});
