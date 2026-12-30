import type { Guild } from "discord.js";
import { getSeasonByDiscordRole } from "@crabcraft/db/queries/seasons";
import { getAssignableRole, isAutomatedRole } from "./discordAccess.js";
import logger from "./logger.js";

export const CLAIM_ROLE_PREFIX = "claim_role:";

// Recheck both Discord and the website mappings on every click.
export async function getClaimableRole(guild: Guild, roleId: string) {
  if (isAutomatedRole(roleId)) return null;
  try {
    const [role, season] = await Promise.all([
      getAssignableRole(guild, roleId),
      getSeasonByDiscordRole(roleId),
    ]);
    if (season && !season.is_current) return null;
    return { role, seasonId: season?.id ?? null };
  } catch (error) {
    logger.warn("Could not validate claimable Discord role", error);
    return null;
  }
}
