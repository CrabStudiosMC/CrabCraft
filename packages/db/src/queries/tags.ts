import { and, eq, inArray, isNotNull, or, sql } from "drizzle-orm";
import { db, type Database } from "../client";
import { cosmeticTags, halloweenPlayerProgress, players, playerTagAudit, playerTags, playerTagState, tagGlyphCatalogues } from "../schema";

type TagTransaction = Parameters<Parameters<Database["transaction"]>[0]>[0];

export const HALLOWEEN_2026_TAG_ID = "halloween-2026-pumpkin";

export function getHalloweenTagSourceKey(eventId: string, minecraftUuid: string): string {
  return `halloween:${eventId}:${minecraftUuid.toLowerCase()}:${HALLOWEEN_2026_TAG_ID}`;
}

export interface TagGrant {
  minecraftUuid: string;
  tagId: string;
  grantedAt: number;
  actor: string;
  source: string;
  reason: string;
  sourceKey?: string;
}

async function lockTagState(tx: TagTransaction, minecraftUuid: string, now: number) {
  await tx.insert(playerTagState).values({ minecraft_uuid: minecraftUuid, updated_at: now }).onConflictDoNothing();
  const [state] = await tx.select().from(playerTagState)
    .where(eq(playerTagState.minecraft_uuid, minecraftUuid)).for("update");
  return state;
}

/** Caller owns the transaction and must notify caches only after it commits. */
export async function grantTagInTransaction(tx: TagTransaction, grant: TagGrant) {
  const minecraftUuid = grant.minecraftUuid.toLowerCase();
  if (!/^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(minecraftUuid)) {
    throw new Error("A canonical Minecraft UUID is required to grant a tag");
  }
  const now = Math.floor(Date.now() / 1000);
  const state = await lockTagState(tx, minecraftUuid, now);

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
  // An earned award supersedes temporary access without disturbing the equipped icon.
  if (!ownershipChanged && grant.sourceKey) {
    await tx.update(playerTags).set({ source: grant.source, granted_by: grant.actor, granted_at: grant.grantedAt })
      .where(and(eq(playerTags.minecraft_uuid, minecraftUuid), eq(playerTags.tag_id, grant.tagId),
        eq(playerTags.source, "discord-role")));
  }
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

export async function revokeTagInTransaction(tx: TagTransaction, revoke: Omit<TagGrant, "grantedAt" | "sourceKey">) {
  const now = Math.floor(Date.now() / 1000);
  const { minecraftUuid, tagId } = revoke;
  const state = await lockTagState(tx, minecraftUuid, now);
  const key = and(eq(playerTags.minecraft_uuid, minecraftUuid), eq(playerTags.tag_id, tagId));
  const [owned] = await tx.select({ source: playerTags.source }).from(playerTags).where(key);
  if (!owned) return false;
  // Recheck under the same player lock used by Velocity, including after a concurrent event award.
  if (owned.source === "discord-role" && revoke.source !== "discord-role") return "role-managed" as const;
  if (revoke.source === "discord-role" && owned.source !== "discord-role") return false;
  await tx.update(playerTagState).set({
    selected_tag_id: state.selected_tag_id === tagId ? null : state.selected_tag_id,
    revision: state.revision + 1n, updated_at: now,
  }).where(eq(playerTagState.minecraft_uuid, minecraftUuid));
  await tx.delete(playerTags).where(key);
  await tx.insert(playerTagAudit).values({
    id: crypto.randomUUID(), minecraft_uuid: minecraftUuid, tag_id: tagId,
    action: "revoke", ownership_changed: true, actor: revoke.actor, source: revoke.source,
    reason: revoke.reason, created_at: now,
  });
  return true;
}

export async function storeTagGlyphCatalogue(report: typeof tagGlyphCatalogues.$inferInsert, database: Database = db) {
  await database.insert(tagGlyphCatalogues).values(report).onConflictDoUpdate({
    target: tagGlyphCatalogues.backend,
    set: { glyph_ids: report.glyph_ids, updated_at: report.updated_at },
    setWhere: sql`${tagGlyphCatalogues.updated_at} < excluded.updated_at`,
  });
}

/** Only called with a complete guild roster matched against the current whitelist. */
export async function syncRoleTags(
  guildId: string,
  members: ReadonlyMap<string, { minecraftUuid: string; roleIds: ReadonlySet<string> }>,
  database: Database = db,
) {
  return database.transaction(async (tx) => {
    // A role remap must never mix old eligibility with a new permanent award policy.
    await tx.execute(sql`select pg_advisory_xact_lock(hashtext('crabcraft:tag-catalogue'))`);
    const definitions = await tx.select({
      id: cosmeticTags.id, role: cosmeticTags.discord_role_id, permanent: cosmeticTags.role_permanent,
      enabled: cosmeticTags.enabled,
    }).from(cosmeticTags).where(isNotNull(cosmeticTags.discord_role_id));
    const roleIds = definitions.map((tag) => tag.role!);
    const existing = await tx.select({
      minecraft_uuid: playerTags.minecraft_uuid, tag_id: playerTags.tag_id, source: playerTags.source,
    }).from(playerTags).where(or(
      eq(playerTags.source, "discord-role"), inArray(playerTags.tag_id, definitions.map((tag) => tag.id)),
    ));
    const changed = new Set<string>();
    if (!definitions.length && !existing.length) return { roleIds, changed: [] };

    const primary = await tx.select({
      discordId: players.discord_id, minecraftUuid: sql<string>`${players.minecraft_uuid}::uuid::text`,
    }).from(players).where(sql`${players.minecraft_uuid} ~* '^[a-f0-9]{8}(-?[a-f0-9]{4}){3}-?[a-f0-9]{12}$'`);
    const receipts = definitions.some((tag) => tag.permanent)
      ? await tx.select({ key: playerTagAudit.source_key }).from(playerTagAudit)
        .where(eq(playerTagAudit.source, "discord-award")) : [];
    const awarded = new Set(receipts.map((receipt) => receipt.key));
    const owned = new Set(existing.map((row) => `${row.minecraft_uuid}:${row.tag_id}`));
    const eligible = new Set<string>();
    const now = Math.floor(Date.now() / 1000);
    for (const { discordId, minecraftUuid } of primary) {
      const member = members.get(discordId);
      if (!member || minecraftUuid.replaceAll("-", "") !== member.minecraftUuid.toLowerCase().replaceAll("-", "")) continue;
      for (const tag of definitions) {
        if (!member.roleIds.has(tag.role!)) continue;
        const key = `${minecraftUuid}:${tag.id}`;
        // A permanent award can be claimed once, even if the member changes their linked account.
        const sourceKey = tag.permanent ? `discord:${guildId}:${discordId}:${tag.id}` : undefined;
        if (sourceKey && awarded.has(sourceKey)) continue;
        eligible.add(key);
        if (!tag.enabled || (!tag.permanent && owned.has(key))) continue;
        const result = await grantTagInTransaction(tx, {
          minecraftUuid, tagId: tag.id, grantedAt: now, actor: "system:discord",
          source: tag.permanent ? "discord-award" : "discord-role", sourceKey,
          reason: `Discord member ${discordId} holds role ${tag.role}`,
        });
        if (result.ownershipChanged) changed.add(minecraftUuid);
      }
    }
    for (const row of existing) {
      if (row.source !== "discord-role" || eligible.has(`${row.minecraft_uuid}:${row.tag_id}`)) continue;
      if (await revokeTagInTransaction(tx, {
        minecraftUuid: row.minecraft_uuid, tagId: row.tag_id, source: "discord-role",
        actor: "system:discord", reason: "Discord role, account link or tag mapping no longer applies",
      })) changed.add(row.minecraft_uuid);
    }
    return { roleIds, changed: [...changed] };
  });
}

/** Historical completion is authoritative; Discord role delivery is unrelated. */
export async function getHalloweenTagBackfillCandidates(database: Database, eventId: string) {
  return database.select({
    minecraftUuid: halloweenPlayerProgress.minecraft_uuid,
    completedAt: halloweenPlayerProgress.completed_at,
    alreadyAwarded: sql<boolean>`${playerTagAudit.id} IS NOT NULL`,
    alreadyOwned: sql<boolean>`${playerTags.tag_id} IS NOT NULL`,
  }).from(halloweenPlayerProgress)
    .leftJoin(playerTagAudit, eq(playerTagAudit.source_key, sql`'halloween:' || ${halloweenPlayerProgress.event_id}
      || ':' || lower(${halloweenPlayerProgress.minecraft_uuid}) || ':' || ${HALLOWEEN_2026_TAG_ID}`))
    .leftJoin(playerTags, and(
      eq(playerTags.minecraft_uuid, sql`lower(${halloweenPlayerProgress.minecraft_uuid})`),
      eq(playerTags.tag_id, HALLOWEEN_2026_TAG_ID),
    )).where(and(
    eq(halloweenPlayerProgress.event_id, eventId), isNotNull(halloweenPlayerProgress.completed_at),
    ));
}

export async function backfillHalloweenTags(database: Database, eventId: string, apply: boolean) {
  if (eventId !== "halloween-2026") throw new Error("Only --event halloween-2026 is supported");
  const candidates = await getHalloweenTagBackfillCandidates(database, eventId);
  const counts = { eligible: candidates.length, new: 0, alreadyAwarded: 0, alreadyOwned: 0 };
  for (const candidate of candidates) {
    if (!apply) {
      if (candidate.alreadyAwarded) counts.alreadyAwarded++;
      else if (candidate.alreadyOwned) counts.alreadyOwned++;
      else counts.new++;
      continue;
    }
    const result = await database.transaction((tx) => grantTagInTransaction(tx, {
      minecraftUuid: candidate.minecraftUuid, tagId: HALLOWEEN_2026_TAG_ID,
      grantedAt: candidate.completedAt!, source: `halloween:${eventId}`, actor: "system:halloween",
      reason: "Completed all three Halloween 2026 challenges",
      sourceKey: getHalloweenTagSourceKey(eventId, candidate.minecraftUuid),
    }));
    if (result.sourceAlreadyRecorded) counts.alreadyAwarded++;
    else if (result.ownershipChanged) counts.new++;
    else counts.alreadyOwned++;
  }
  return counts;
}
