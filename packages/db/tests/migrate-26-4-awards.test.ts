import { expect, test } from "bun:test";
import { planAwardUpdates } from "../scripts/migrate-26-4-awards";
import seed from "../seeds/awards.json";

const additions = [
  "minecraft:frostbite", "minecraft:packed_ice_bricks", "minecraft:polished_calcite_bricks", "minecraft:snow_bricks",
];
const current = seed.filter(({ id }) => ["kill_zombie", "mine_ice", "place_masonry"].includes(id))
  .map(({ id, description, reader }) => ({
    id, description, reader_type: reader.type, reader_path: reader.path, reader_patterns: reader.patterns!,
  }));
const previous = current.map((row) => ({
  ...row,
  description: row.id === "kill_zombie" ? "Zombies, husks and drowned killed" : row.description,
  reader_patterns: row.reader_patterns.filter((pattern) => !additions.includes(pattern)),
}));

test("upgrading old defaults matches the seeded readers and repeating the migration does nothing", () => {
  const patches = planAwardUpdates(previous);
  expect(patches).toHaveLength(3);
  const upgraded = previous.map((row) => ({ ...row, ...patches.find(({ id }) => id === row.id) }));
  const sorted = (row: typeof current[number]) => ({ ...row, reader_patterns: [...row.reader_patterns].sort() });
  expect(upgraded.map(sorted)).toEqual(current.map(sorted));
  expect(planAwardUpdates(upgraded)).toEqual([]);
});

test("only the original kill_zombie description is updated when the patterns already match", () => {
  const rows = current.map((row) => ({
    ...row, description: "Zombies, husks and drowned killed",
  }));
  expect(planAwardUpdates(rows)).toEqual([
    { id: "kill_zombie", description: "Zombies, zombie villagers, husks, drowned and frostbites killed" },
  ]);
});

test("custom patterns stay in order, custom descriptions survive and unrelated fields are never written", () => {
  const custom = previous.map((row) => ({
    ...row, description: "Custom", enabled: false,
    reader_patterns: ["my:custom_.*", "minecraft:packed_ice_bricks"],
  }));
  expect(planAwardUpdates(custom)).toEqual([
    { id: "kill_zombie", reader_patterns: ["my:custom_.*", "minecraft:packed_ice_bricks", "minecraft:frostbite"] },
    {
      id: "place_masonry",
      reader_patterns: ["my:custom_.*", "minecraft:packed_ice_bricks", "minecraft:polished_calcite_bricks", "minecraft:snow_bricks"],
    },
  ]);
});

test("missing or incompatible readers stop the whole plan", () => {
  expect(() => planAwardUpdates(previous.slice(1))).toThrow("Missing award");
  for (const invalid of [
    { reader_type: "int" }, { reader_path: ["minecraft:killed"] },
    { reader_path: ["minecraft:used", "extra"] }, { reader_patterns: null }, { reader_patterns: ["ok", 1] },
  ]) {
    const rows = previous.map((row) => row.id === "place_masonry" ? { ...row, ...invalid } : row);
    expect(() => planAwardUpdates(rows)).toThrow("Unexpected reader for place_masonry");
  }
});

test("the command defaults to an offline preview and requires an explicit, configured apply", () => {
  const run = (...args: string[]) => Bun.spawnSync(
    [process.execPath, `${import.meta.dir}/../scripts/migrate-26-4-awards.ts`, ...args],
    { env: { ...process.env, DATABASE_URL: "" } },
  );
  const preview = run();
  expect(preview.exitCode).toBe(0);
  expect(preview.stdout.toString()).toContain("Preview only");
  expect(run("--apply").stderr.toString()).toContain("DATABASE_URL is required");
  expect(run("--apply", "--dry-run").exitCode).not.toBe(0);
});
