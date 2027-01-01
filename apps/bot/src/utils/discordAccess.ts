import { PermissionFlagsBits, type BaseInteraction, type ChatInputCommandInteraction, type Guild } from "discord.js";
import { getDiscordAccess } from "@crabcraft/db/queries/access";
import { getSeasonByDiscordRole } from "@crabcraft/db/queries/seasons";
import * as appDb from "./appDb.js";
import config from "./config.js";
import { privateError } from "./embeds.js";
import logger from "./logger.js";

export async function getModeratorRoleId(guildId: string | null): Promise<string | null> {
  if (!guildId || guildId !== config.GUILD_ID) return null;
  try {
    const { moderator_role_id } = await getDiscordAccess(guildId);
    return moderator_role_id !== guildId ? moderator_role_id : null;
  } catch (error) {
    logger.error("Could not load the Discord moderator role", error);
    return null;
  }
}

// Use the member supplied with this interaction, including each confirmation.
function hasRole(interaction: BaseInteraction, roleId: string | null): boolean {
  const { member, guildId } = interaction;
  if (!member || !roleId || roleId === guildId || guildId !== config.GUILD_ID) return false;
  return Array.isArray(member.roles)
    ? member.roles.includes(roleId)
    : member.roles.cache.has(roleId);
}

export async function isModerator(interaction: BaseInteraction): Promise<boolean> {
  return hasRole(interaction, await getModeratorRoleId(interaction.guildId));
}

export function isCouncilMember(interaction: BaseInteraction): boolean {
  return hasRole(interaction, config.COUNCIL_ROLE_ID);
}

export function isAutomatedRole(roleId: string): boolean {
  return [
    config.PUNISHED_ROLE_ID,
    config.LIVE_ROLE_ID,
    config.BINGO_LINE_ROLE_ID,
    config.BINGO_BLACKOUT_ROLE_ID,
  ].includes(roleId);
}

export async function getAssignableRole(guild: Guild, roleId: string) {
  if (!roleId || guild.id !== config.GUILD_ID) throw new Error("Invalid role or guild");
  const [access, role] = await Promise.all([
    getDiscordAccess(guild.id),
    guild.roles.fetch(roleId, { force: true }),
  ]);
  const protectedRoles = [
    guild.id,
    config.ADMIN_ROLE_ID,
    config.COUNCIL_ROLE_ID,
    access.admin_role_id,
    access.moderator_role_id,
    access.game_master_role_id,
  ];
  if (!role || role.managed || !role.editable || protectedRoles.includes(roleId) ||
      role.permissions.any([
        PermissionFlagsBits.Administrator,
        PermissionFlagsBits.ManageRoles,
        PermissionFlagsBits.ManageGuild,
        PermissionFlagsBits.ManageChannels,
        PermissionFlagsBits.ManageWebhooks,
        PermissionFlagsBits.ManageMessages,
        PermissionFlagsBits.ModerateMembers,
        PermissionFlagsBits.KickMembers,
        PermissionFlagsBits.BanMembers,
      ])) {
    throw new Error("Cannot automatically assign or remove a protected Discord role");
  }
  return role;
}

// Automated rewards and punishments must never bypass a season's whitelist.
export async function assertAutomatedRole(guild: Guild, roleId: string): Promise<void> {
  if (await getSeasonByDiscordRole(roleId)) throw new Error("Cannot automate a season role");
  await getAssignableRole(guild, roleId);
}

export async function getSeasonAccess(guild: Guild) {
  try {
    const season = await appDb.getCurrentSeason();
    if (!season?.discord_role_id || isAutomatedRole(season.discord_role_id)) return null;
    await getAssignableRole(guild, season.discord_role_id);
    return { id: season.id, name: season.name, roleId: season.discord_role_id };
  } catch (error) {
    logger.error("Could not load the current season role", error);
    return null;
  }
}

export async function requireModerator(interaction: ChatInputCommandInteraction) {
  if (interaction.guild && await isModerator(interaction)) return true;
  await interaction.reply(privateError(interaction.guild
    ? "**Missing permissions**"
    : "**Error!** This command can only be used in a server"));
  return false;
}
