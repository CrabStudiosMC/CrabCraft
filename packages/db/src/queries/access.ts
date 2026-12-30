import { eq, inArray, sql } from "drizzle-orm";
import { db } from "../client";
import { discordAccess, seasons } from "../schema";

export type DiscordAccess = Omit<typeof discordAccess.$inferSelect, "guild_id">;
export class AccessError extends Error {}

export async function getDiscordAccess(guildId: string): Promise<DiscordAccess> {
  const [access] = await db.select({
    admin_role_id: discordAccess.admin_role_id,
    moderator_role_id: discordAccess.moderator_role_id,
    game_master_role_id: discordAccess.game_master_role_id,
  }).from(discordAccess).where(eq(discordAccess.guild_id, guildId));
  return access ?? { admin_role_id: null, moderator_role_id: null, game_master_role_id: null };
}

export async function setDiscordAccess(guildId: string, access: DiscordAccess) {
  const ids = Object.values(access).filter((id): id is string => id !== null);
  if (!/^\d{17,20}$/.test(guildId) || ids.some((id) => !/^\d{17,20}$/.test(id) || id === guildId)) {
    throw new AccessError("Select a valid Discord role.");
  }
  await db.transaction(async (tx) => {
    // Serialise against season edits so a role granted to players cannot become a staff role.
    await tx.execute(sql`LOCK TABLE seasons IN SHARE ROW EXCLUSIVE MODE`);
    const [conflict] = await tx.select({ name: seasons.name }).from(seasons)
      .where(inArray(seasons.discord_role_id, ids)).limit(1);
    if (conflict) throw new AccessError(`A player role for ${conflict.name} cannot grant staff access.`);
    await tx.insert(discordAccess).values({ guild_id: guildId, ...access })
      .onConflictDoUpdate({ target: discordAccess.guild_id, set: access });
  });
}
