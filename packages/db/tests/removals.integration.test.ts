import { expect, test } from "bun:test";
import { drizzle } from "drizzle-orm/postgres-js";
import postgres from "postgres";
import { removePlayerAlt } from "../src/queries/bot";
import { removeStreamChannelForUser } from "../src/queries/web";
import * as schema from "../src/schema";

const url = process.env.CRABCRAFT_TEST_DATABASE_URL;

test.skipIf(!url)("only a deletion by the owner reports a changed row", async () => {
  const client = postgres(url!, { max: 1, connection: { search_path: "pg_temp" } });
  const db = drizzle(client, { schema });
  try {
    await client`CREATE TEMP TABLE player_alts (discord_id text, minecraft_uuid text)`;
    await client`CREATE TEMP TABLE stream_channels (discord_user_id text, platform text, channel_id text)`;
    await client`INSERT INTO player_alts VALUES ('owner', 'alt')`;
    await client`INSERT INTO stream_channels VALUES ('owner', 'youtube', 'channel')`;

    for (const remove of [
      (user: string) => removePlayerAlt(user, "alt", db),
      (user: string) => removeStreamChannelForUser("youtube", "channel", user, db),
    ]) {
      expect(await remove("other")).toBe(false);
      expect(await remove("owner")).toBe(true);
      expect(await remove("owner")).toBe(false);
    }
  } finally {
    await client.end();
  }
});
