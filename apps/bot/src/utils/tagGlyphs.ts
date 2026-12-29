import type Redis from "ioredis";
import { storeTagGlyphCatalogue } from "@crabcraft/db/queries/tags";
import logger from "./logger.js";

/** Keep the last report per backend so the admin page can flag stale packs. */
export async function syncTagGlyphs(redis: Redis): Promise<void> {
  try {
    const reports = await redis.hgetall("crabcraft:tags:glyphs");
    for (const [backend, raw] of Object.entries(reports)) {
      try {
        const { glyph_ids, updated_at } = JSON.parse(raw);
        if (!backend.trim() || !Number.isInteger(updated_at) || !Array.isArray(glyph_ids)
          || !glyph_ids.every((id) => typeof id === "string" && /^[a-z0-9][a-z0-9_-]{0,127}$/.test(id))) {
          throw new Error("Invalid glyph report");
        }
        await storeTagGlyphCatalogue({ backend, glyph_ids, updated_at });
      } catch (error) {
        logger.warn(`Could not update Nexo glyphs for ${backend}:`, error);
      }
    }
  } catch (error) {
    logger.warn("Could not read Nexo glyph reports:", error);
  }
}
