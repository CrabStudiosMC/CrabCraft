import { describe, expect, test } from "bun:test";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import sharp from "sharp";
import { writeLocalWrappedTextures } from "../scripts/download-textures";
import { parseMobs } from "../scripts/generate-hunt-catalogues";
import { mcIdToTextureCandidates } from "../src/lib/mc-textures";

describe("hunt catalogue generation", () => {
  test("excludes future mobs listed after the stable Java mobs", () => {
    const entries = parseMobs([
      "=== Passive mobs ===", "{{Mob icon|Cow}}",
      "=== Neutral mobs ===", "{{Mob icon|Enderman}}",
      "=== Hostile mobs ===", "{{Mob icon|Creeper}}", "{{Mob icon|Frostbite|image-size=64px}}",
      "=== Upcoming mobs ===", "{{Mob icon|Blub}}",
      "=== Creators or Education mobs ===", "{{Mob icon|Agent}}",
    ].join("\n"));
    expect(entries.map((entry) => entry.name)).toEqual(["Cow", "Enderman", "Creeper", "Frostbite"]);
  });

  test("accepts the previous education heading when there is no upcoming section", () => {
    const entries = parseMobs([
      "=== Passive mobs ===", "{{Mob icon|Cow}}",
      "=== Creators or education mobs ===", "{{Mob icon|Agent}}",
    ].join("\n"));
    expect(entries.map((entry) => entry.name)).toEqual(["Cow"]);
  });

  test("Wrapped can display Deep Freeze favourites using the local previews", async () => {
    const root = mkdtempSync(join(tmpdir(), "crabcraft-wrapped-"));
    try {
      await writeLocalWrappedTextures(root);
      for (const path of [
        "block/polished_calcite_brick_stairs.png",
        "block/brittle_ice.png",
        "item/ice_ball.png",
        "item/music_disc_flurry.png",
        "entity/frostbite.png",
      ]) {
        const id = path.split("/")[1].slice(0, -4);
        expect(mcIdToTextureCandidates(`minecraft:${id}`)).toContain(path);
        const image = await sharp(join(root, path)).metadata();
        expect([image.format, image.width, image.height]).toEqual(["png", 32, 32]);
      }
    } finally {
      rmSync(root, { recursive: true, force: true });
    }
  });
});
