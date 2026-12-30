import { PermissionFlagsBits, type Role } from "discord.js";
import config from "./config.js";

export const CLAIM_ROLE_PREFIX = "claim_role:";

// Check again on each click in case a role gains staff permissions after posting.
export function isClaimableRole(role: Role): boolean {
  return (
    role.id !== role.guild.id &&
    role.id !== config.MOD_ROLE_ID &&
    role.id !== config.COUNCIL_ROLE_ID &&
    role.id !== config.PUNISHED_ROLE_ID &&
    role.editable &&
    !role.permissions.any([
      PermissionFlagsBits.Administrator,
      PermissionFlagsBits.ManageRoles,
      PermissionFlagsBits.ManageGuild,
      PermissionFlagsBits.ManageChannels,
      PermissionFlagsBits.ManageWebhooks,
      PermissionFlagsBits.ManageMessages,
      PermissionFlagsBits.ModerateMembers,
      PermissionFlagsBits.KickMembers,
      PermissionFlagsBits.BanMembers,
    ])
  );
}
