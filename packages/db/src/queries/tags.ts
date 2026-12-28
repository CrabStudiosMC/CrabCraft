import { eq, sql } from "drizzle-orm";
import type { Database } from "../client";
import { cosmeticTags, playerTagAudit, playerTags, playerTagState } from "../schema";

type TagTransaction = Parameters<Parameters<Database["transaction"]>[0]>[0];

export interface TagGrant {
  minecraftUuid: string;
  tagId: string;
  grantedAt: number;
  actor: string;
  source: string;
  reason: string;
  sourceKey?: string;
}

/** Caller owns the transaction and must notify caches only after it commits. */
export async function grantTagInTransaction(tx: TagTransaction, grant: TagGrant) {
  const minecraftUuid = grant.minecraftUuid.toLowerCase();
  if (!/^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(minecraftUuid)) {
    throw new Error("A canonical Minecraft UUID is required to grant a tag");
  }
  const now = Math.floor(Date.now() / 1000);
  await tx.insert(playerTagState).values({ minecraft_uuid: minecraftUuid, updated_at: now }).onConflictDoNothing();
  const [state] = await tx.select().from(playerTagState)
    .where(eq(playerTagState.minecraft_uuid, minecraftUuid)).for("update");

  if (grant.sourceKey) {
    const [receipt] = await tx.select({ id: playerTagAudit.id }).from(playerTagAudit)
      .where(eq(playerTagAudit.source_key, grant.sourceKey));
    if (receipt) return { ownershipChanged: false, sourceAlreadyRecorded: true, revision: state.revision };
  }
  const [definition] = await tx.select({ id: cosmeticTags.id }).from(cosmeticTags)
    .where(eq(cosmeticTags.id, grant.tagId));
  if (!definition) throw new Error(`Unknown cosmetic tag: ${grant.tagId}`);

  const inserted = await tx.insert(playerTags).values({
    minecraft_uuid: minecraftUuid, tag_id: grant.tagId, granted_at: grant.grantedAt,
    source: grant.source, granted_by: grant.actor,
  }).onConflictDoNothing().returning({ id: playerTags.tag_id });
  const ownershipChanged = inserted.length > 0;
  // An automatic source is consumed even when another source already unlocked it.
  if (ownershipChanged || grant.sourceKey) {
    await tx.insert(playerTagAudit).values({
      id: crypto.randomUUID(), minecraft_uuid: minecraftUuid, tag_id: grant.tagId,
      action: "grant", ownership_changed: ownershipChanged, actor: grant.actor,
      source: grant.source, reason: grant.reason, created_at: now, source_key: grant.sourceKey ?? null,
    });
  }
  if (ownershipChanged) {
    await tx.update(playerTagState).set({ revision: sql`${playerTagState.revision} + 1`, updated_at: now })
      .where(eq(playerTagState.minecraft_uuid, minecraftUuid));
  }
  return { ownershipChanged, sourceAlreadyRecorded: false, revision: state.revision + (ownershipChanged ? 1n : 0n) };
}
