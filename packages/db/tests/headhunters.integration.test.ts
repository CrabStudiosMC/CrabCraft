import { expect, test } from "bun:test";
import { randomInt, randomUUID } from "node:crypto";
import { generateDrizzleJson, generateMigration } from "drizzle-kit/api";
import { drizzle } from "drizzle-orm/postgres-js";
import postgres from "postgres";
import { getHeadHunters, saveHeadHunterScores } from "../src/queries/headhunters";
import * as schema from "../src/schema";

const url = process.env.CRABCRAFT_TEST_DATABASE_URL;

test.skipIf(!url)("hunter-only saves inherit corrections until an explicit bounty, including zero", async () => {
  const namespace = `hunter_test_${randomUUID().replaceAll("-", "")}`;
  const client = postgres(url!, { max: 1, connection: { search_path: namespace } });
  const database = drizzle(client, { schema });
  try {
    await client.unsafe(`CREATE SCHEMA "${namespace}"`);
    const { playerRoleEnum, players, seasons, headHuntersScores } = schema;
    const tables = { playerRoleEnum, players, seasons, headHuntersScores };
    const ddl = await generateMigration(generateDrizzleJson({}), generateDrizzleJson(tables));
    for (const statement of ddl) await client.unsafe(statement.replaceAll('"public".', `"${namespace}".`));

    const uuid = randomUUID();
    const [season] = await database.insert(seasons).values({
      id: randomUUID(), name: randomUUID(), is_current: true,
    }).returning();
    await database.insert(players).values({
      discord_id: randomUUID(), discord_username: randomUUID(), minecraft_uuid: uuid, minecraft_username: randomUUID(),
    });
    const read = async (month: string) => (await getHeadHunters(season.id, month, false, database))[0];
    const save = (month: string, previousHunter: number, previousBounty: number, hunter: number, bounty: number) =>
      saveHeadHunterScores(season, month, [{ uuid, previousHunter, previousBounty, hunter, bounty }], database);

    const year = randomInt(2100, 2900);
    const first = `${year}-12`, next = `${year + 1}-01`, later = `${year + 1}-03`;
    const hunter = randomInt(1, 100), original = randomInt(100, 200), revised = randomInt(1, 99);
    expect(await save(first, 0, 0, hunter, original)).toBe(true);
    expect(await save(next, 0, original, hunter, original)).toBe(true);
    expect(await save(first, hunter, original, hunter, revised)).toBe(true);
    expect(await read(next)).toMatchObject({ hunter, bounty: revised });
    expect(await read(later)).toMatchObject({ hunter: 0, bounty: revised });

    // A stale form can still change hunter points, but cannot overwrite a newer bounty.
    expect(await save(next, hunter, original, hunter, 0)).toBe(false);
    expect(await save(next, hunter, original, hunter + 1, original)).toBe(true);
    expect(await read(next)).toMatchObject({ hunter: hunter + 1, bounty: revised });
    expect(await save(next, hunter + 1, revised, hunter + 1, 0)).toBe(true);
    expect(await save(next, hunter + 1, 0, hunter, 0)).toBe(true);
    expect(await save(first, hunter, revised, hunter, original)).toBe(true);
    expect(await read(next)).toMatchObject({ hunter, bounty: 0 });
    expect(await read(later)).toMatchObject({ hunter: 0, bounty: 0 });
  } finally {
    await client.unsafe(`DROP SCHEMA IF EXISTS "${namespace}" CASCADE`);
    await client.end();
  }
});
