import { expect, test } from "bun:test";
import { parseStats } from "../scripts/backfill-season-stats";

test("26.4.1 item use includes ice ball throws without inflating blocks placed", () => {
  const stats = {
    "minecraft:used": {
      "minecraft:ice_ball": 17, "minecraft:snowball": 3, "minecraft:iron_pickaxe": 4,
      "minecraft:music_disc_flurry": 2, "minecraft:frostbite_spawn_egg": 1,
      "minecraft:ice_crystal": 2, "minecraft:oak_log": 3, "minecraft:packed_ice_bricks": 1,
      "minecraft:polished_calcite_brick_stairs": 5, "minecraft:snow_bricks": 2,
    },
  };
  for (const input of [stats, { DataVersion: 5141, stats }]) {
    const result = parseStats(JSON.stringify(input));
    expect(result.total_blocks_placed).toBe(13);
    expect(JSON.parse(result.top_item_used!)).toEqual({ id: "minecraft:ice_ball", count: 17 });
  }
});

test("missing and projectile-only stats both produce zero placements", () => {
  for (const input of [{}, { "minecraft:used": { "minecraft:ice_ball": 3 } }]) {
    expect(parseStats(JSON.stringify(input)).total_blocks_placed).toBe(0);
  }
});
