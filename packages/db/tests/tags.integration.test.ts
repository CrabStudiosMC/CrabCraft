import { afterAll, beforeAll, beforeEach, describe, expect, test } from "bun:test";
import { eq } from "drizzle-orm";
import { drizzle } from "drizzle-orm/postgres-js";
import { generateDrizzleJson, generateMigration } from "drizzle-kit/api";
import postgres from "postgres";
import * as schema from "../src/schema";
import { grantTagInTransaction } from "../src/queries/tags";
import catalogue from "../seeds/tags.json";

const url = process.env.CRABCRAFT_TEST_DATABASE_URL;
const namespace = `tag_test_${crypto.randomUUID().replaceAll("-", "")}`;
const tagId = catalogue[0].id;
const completedAt = 1_790_300_000;
let admin: ReturnType<typeof postgres>;
let client: ReturnType<typeof postgres>;
let database: ReturnType<typeof drizzle<typeof schema>>;
const tables = {
  cosmeticTags: schema.cosmeticTags, playerTags: schema.playerTags,
  playerTagState: schema.playerTagState, playerTagAudit: schema.playerTagAudit,
};
const grant = (minecraftUuid: string, sourceKey?: string) => ({
  minecraftUuid, tagId, grantedAt: completedAt,
  actor: "system:test", source: "test", reason: "Completed challenges", sourceKey,
});
async function state(uuid: string) {
  const [row] = await database.select().from(schema.playerTagState).where(eq(schema.playerTagState.minecraft_uuid, uuid));
  return row;
}
async function revokeForTest(uuid: string) {
  // Exercise the same state-lock contract as the independent Java staff writer.
  await database.transaction(async (tx) => {
    await tx.select().from(schema.playerTagState).where(eq(schema.playerTagState.minecraft_uuid, uuid)).for("update");
    await tx.update(schema.playerTagState).set({ selected_tag_id: null }).where(eq(schema.playerTagState.minecraft_uuid, uuid));
    await tx.delete(schema.playerTags).where(eq(schema.playerTags.minecraft_uuid, uuid));
  });
}

describe.skipIf(!url)("Tag transactions in disposable PostgreSQL schema", () => {
  beforeAll(async () => {
    // Never fall back to DATABASE_URL: the caller must explicitly provide a test database.
    admin = postgres(url!, { max: 1 });
    await admin.unsafe(`CREATE SCHEMA "${namespace}"`);
    client = postgres(url!, { max: 6, connection: { search_path: namespace } });
    database = drizzle(client, { schema });
    const ddl = await generateMigration(generateDrizzleJson({}), generateDrizzleJson(tables));
    for (const statement of ddl) await client.unsafe(statement.replaceAll('"public".', `"${namespace}".`));
  });
  beforeEach(async () => {
    await client.unsafe("TRUNCATE cosmetic_tags, player_tags, player_tag_state, player_tag_audit CASCADE");
    await database.insert(schema.cosmeticTags).values(catalogue);
  });
  afterAll(async () => {
    if (client) await client.end({ timeout: 5 });
    if (admin) {
      await admin.unsafe(`DROP SCHEMA IF EXISTS "${namespace}" CASCADE`);
      await admin.end({ timeout: 5 });
    }
  });

  test("concurrent duplicate grants create one ownership/audit and never auto-select", async () => {
    const uuid = crypto.randomUUID();
    const outcomes = await Promise.all(Array.from({ length: 5 }, () => database.transaction((tx) => grantTagInTransaction(tx, grant(uuid)))));
    expect(outcomes.filter((result) => result.ownershipChanged)).toHaveLength(1);
    expect(await state(uuid)).toMatchObject({ revision: 1n, selected_tag_id: null });
    expect(await database.select().from(schema.playerTags)).toHaveLength(1);
    expect(await database.select().from(schema.playerTagAudit)).toHaveLength(1);
  });

  test("automatic receipt survives revoke; an existing manual owner still consumes its first automatic source", async () => {
    const uuid = crypto.randomUUID();
    const sourceKey = `test:${uuid}:${tagId}`;
    await database.transaction((tx) => grantTagInTransaction(tx, grant(uuid)));
    const automatic = await database.transaction((tx) => grantTagInTransaction(tx, grant(uuid, sourceKey)));
    expect(automatic).toEqual({ ownershipChanged: false, sourceAlreadyRecorded: false, revision: 1n });
    const receipts = await database.select().from(schema.playerTagAudit).where(eq(schema.playerTagAudit.source_key, sourceKey));
    expect(receipts).toHaveLength(1);
    expect(receipts[0].ownership_changed).toBe(false);
    await revokeForTest(uuid);
    const replay = await database.transaction((tx) => grantTagInTransaction(tx, grant(uuid, sourceKey)));
    expect(replay.sourceAlreadyRecorded).toBe(true);
    expect(await database.select().from(schema.playerTags)).toHaveLength(0);
    expect((await database.transaction((tx) => grantTagInTransaction(tx, grant(uuid)))).ownershipChanged).toBe(true);
  });

  test("real constraints reject unowned selections, negative revisions and duplicate automatic keys", async () => {
    const uuid = crypto.randomUUID();
    await database.transaction((tx) => grantTagInTransaction(tx, grant(uuid)));
    await expect(database.update(schema.playerTagState).set({ selected_tag_id: "not-owned" })
      .where(eq(schema.playerTagState.minecraft_uuid, uuid)).execute()).rejects.toThrow();
    await expect(database.update(schema.playerTagState).set({ revision: -1n })
      .where(eq(schema.playerTagState.minecraft_uuid, uuid)).execute()).rejects.toThrow();
    const audit = {
      id: crypto.randomUUID(), minecraft_uuid: uuid, tag_id: tagId,
      action: "grant", ownership_changed: false, actor: "test", source: "test", reason: "test", created_at: completedAt, source_key: "unique-test",
    };
    await database.insert(schema.playerTagAudit).values(audit);
    await expect(database.insert(schema.playerTagAudit).values({ ...audit, id: crypto.randomUUID() }).execute()).rejects.toThrow();
    expect(await state(uuid)).toMatchObject({ revision: 1n, selected_tag_id: null });
  });

  test("failed transaction rolls back ownership, revision, state and audit", async () => {
    const uuid = crypto.randomUUID();
    await expect(database.transaction(async (tx) => {
      await grantTagInTransaction(tx, grant(uuid, `test:${uuid}:${tagId}`));
      throw new Error("synthetic failure after award");
    })).rejects.toThrow("synthetic failure");
    expect(await state(uuid)).toBeUndefined();
    expect(await database.select().from(schema.playerTags)).toHaveLength(0);
    expect(await database.select().from(schema.playerTagAudit)).toHaveLength(0);
  });

  test("revisions above the JavaScript safe integer range retain exact bigint precision", async () => {
    const uuid = crypto.randomUUID();
    await database.transaction((tx) => grantTagInTransaction(tx, grant(uuid)));
    await database.update(schema.playerTagState).set({ revision: 9_007_199_254_740_992n })
      .where(eq(schema.playerTagState.minecraft_uuid, uuid));
    await database.insert(schema.cosmeticTags).values({ ...catalogue[0], id: "second-tag" });
    const result = await database.transaction((tx) => grantTagInTransaction(tx, { ...grant(uuid), tagId: "second-tag" }));
    expect(result.revision).toBe(9_007_199_254_740_993n);
    expect((await state(uuid)).revision).toBe(result.revision);
  });
});
