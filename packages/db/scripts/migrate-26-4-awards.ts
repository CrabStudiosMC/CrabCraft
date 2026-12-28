/** Add Deep Freeze statistics to existing readers without reseeding the catalogue. */
import type { awards } from "../src/schema";

const changes = [
  { id: "kill_zombie", path: "minecraft:killed", add: ["minecraft:frostbite"] },
  { id: "mine_ice", path: "minecraft:mined", add: ["minecraft:packed_ice_bricks"] },
  {
    id: "place_masonry",
    path: "minecraft:used",
    add: ["minecraft:packed_ice_bricks", "minecraft:polished_calcite_bricks", "minecraft:snow_bricks"],
  },
];
const oldDescription = "Zombies, husks and drowned killed";
const newDescription = "Zombies, zombie villagers, husks, drowned and frostbites killed";

type Reader = Pick<typeof awards.$inferSelect, "id" | "description" | "reader_type" | "reader_path" | "reader_patterns">;

export function planAwardUpdates(rows: readonly Reader[]) {
  const updates: { id: string; reader_patterns?: string[]; description?: string }[] = [];
  for (const { id, path, add } of changes) {
    const row = rows.find((row) => row.id === id);
    if (!row) throw new Error(`Missing award ${id}`);
    const patterns = row.reader_patterns;
    if (row.reader_type !== "match-sum" || !Array.isArray(row.reader_path)
      || row.reader_path.length !== 1 || row.reader_path[0] !== path
      || !Array.isArray(patterns) || !patterns.every((pattern) => typeof pattern === "string")) {
      throw new Error(`Unexpected reader for ${id}. Review its configuration before migrating.`);
    }
    const missing = add.filter((pattern) => !patterns.includes(pattern));
    const updateDescription = id === "kill_zombie" && row.description === oldDescription;
    if (missing.length || updateDescription) {
      updates.push({
        id,
        ...(missing.length && { reader_patterns: [...patterns, ...missing] }),
        ...(updateDescription && { description: newDescription }),
      });
    }
  }
  return updates;
}

if (import.meta.main) {
  const args = Bun.argv.slice(2);
  if (args.length > 1 || (args.length && args[0] !== "--apply")) {
    throw new Error("Usage: bun packages/db/scripts/migrate-26-4-awards.ts [--apply]");
  }
  if (!args.length) {
    for (const { id, add } of changes) console.log(`${id} will add any missing patterns for ${add.join(", ")}.`);
    console.log("The original kill_zombie description will also be updated if unchanged.");
    console.log("Preview only. Set DATABASE_URL and add --apply to update the definitions.");
  } else {
    if (!process.env.DATABASE_URL?.trim()) throw new Error("DATABASE_URL is required");
    const { eq, inArray, sql } = await import("drizzle-orm");
    const { awards } = await import("../src/schema");
    const { db, closeDatabase } = await import("../src/client");
    try {
      const count = await db.transaction(async (tx) => {
        const rows = await tx.select().from(awards)
          .where(inArray(awards.id, changes.map(({ id }) => id)))
          .orderBy(awards.id).for("update");
        const updates = planAwardUpdates(rows);
        for (const { id, ...fields } of updates) {
          await tx.update(awards).set({
            ...fields,
            updated_at: sql`EXTRACT(EPOCH FROM NOW())::INTEGER`,
          }).where(eq(awards.id, id));
        }
        return updates.length;
      });
      console.log(`Updated ${count} award definitions. Reload Velocity to pick up changes.`);
    } finally {
      await closeDatabase();
    }
  }
}
