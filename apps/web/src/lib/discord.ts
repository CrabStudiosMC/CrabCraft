import { unstable_cache } from "next/cache";
import { getDiscordAccess } from "@crabcraft/db/queries/access";
import { getCurrentSeason } from "@crabcraft/db/queries/seasons";

export const DISCORD_GUILD_ID = process.env.DISCORD_GUILD_ID?.trim() ?? "";
export const BOOTSTRAP_ADMIN_ROLE_ID = process.env.DISCORD_ADMIN_ROLE_ID?.trim() ?? "";

interface DiscordGuildMember {
  roles?: string[];
  user?: { id?: string };
}

interface DiscordOption {
  id: string;
  name: string;
}

interface DiscordPermissions {
  isAdmin: boolean;
  staffRole: "moderator" | "game_master" | null;
}

async function guildRequest<T>(path: string, timeout = 3000): Promise<T> {
  const token = process.env.DISCORD_BOT_TOKEN;
  if (!token || !DISCORD_GUILD_ID) throw new Error("Discord is not configured.");
  const response = await fetch(`https://discord.com/api/v10/guilds/${DISCORD_GUILD_ID}/${path}`, {
    headers: { Authorization: `Bot ${token}` },
    cache: "no-store",
    signal: AbortSignal.timeout(timeout),
  });
  if (!response.ok) throw new Error(`Discord request failed with ${response.status}`);
  return response.json();
}

async function guildRoles() {
  const roles = await guildRequest<(DiscordOption & { managed: boolean; position: number; permissions: string })[]>("roles", 5000);
  return roles.filter((role) => /^\d{17,20}$/.test(role.id) && role.id !== DISCORD_GUILD_ID && role.name !== "@everyone");
}

export async function getDiscordTagRoles(): Promise<DiscordOption[] | null> {
  try {
    // Tags can follow managed roles, such as a Discord subscription.
    return (await guildRoles())
      .map(({ id, name }) => ({ id, name }))
      .sort((a, b) => a.name.localeCompare(b.name));
  } catch (error) {
    console.error("Unable to list Discord roles for tags", error);
    return null;
  }
}

async function selectableRoles() {
  const roles = await guildRoles();
  return roles
    .filter((role) => !role.managed)
    .sort((a, b) => b.position - a.position);
}

export async function listDiscordRoles(): Promise<DiscordOption[]> {
  return (await selectableRoles()).map(({ id, name }) => ({ id, name }));
}

export async function listDiscordSeasonRoles(): Promise<DiscordOption[]> {
  const [roles, access] = await Promise.all([selectableRoles(), getDiscordAccess(DISCORD_GUILD_ID)]);
  const staff = [BOOTSTRAP_ADMIN_ROLE_ID, access.admin_role_id, access.moderator_role_id, access.game_master_role_id];
  const elevated = (1n << 3n) | (1n << 28n); // Discord Administrator and Manage Roles
  return roles
    .filter((role) => !staff.includes(role.id) && (BigInt(role.permissions) & elevated) === 0n)
    .map(({ id, name }) => ({ id, name }));
}

export async function listDiscordGalleryChannels(): Promise<DiscordOption[]> {
  const channels = await guildRequest<(DiscordOption & { type: number })[]>("channels");
  return channels
    .filter((channel) => channel.type === 15 || channel.type === 16) // Forum and media channels
    .sort((a, b) => a.name.localeCompare(b.name))
    .map(({ id, name }) => ({ id, name }));
}

export async function getDiscordPermissions(discordId: string): Promise<DiscordPermissions> {
  const none = { isAdmin: false, staffRole: null };
  if (!DISCORD_GUILD_ID || !process.env.DISCORD_BOT_TOKEN || !/^\d{17,20}$/.test(discordId)) return none;

  try {
    const member = await guildRequest<DiscordGuildMember>(`members/${discordId}`);
    if (member.user?.id !== discordId || !Array.isArray(member.roles)) return none;
    const roles = member.roles;
    const has = (id?: string | null) => !!id && id !== DISCORD_GUILD_ID && roles.includes(id);

    // The fixed administrator role can recover access if the mapping is unavailable.
    const access = await getDiscordAccess(DISCORD_GUILD_ID).catch(() => {
      console.error("Discord permission settings unavailable");
      return null;
    });
    return {
      isAdmin: has(BOOTSTRAP_ADMIN_ROLE_ID) || has(access?.admin_role_id),
      staffRole: has(access?.moderator_role_id) ? "moderator"
        : has(access?.game_master_role_id) ? "game_master" : null,
    };
  } catch {
    return none;
  }
}

async function fetchWhitelistedPlayerCount(roleId: string): Promise<number> {
  let after = "0";
  let playerCount = 0;

  while (true) {
    const members = await guildRequest<DiscordGuildMember[]>(`members?limit=1000&after=${after}`, 15000);
    playerCount += members.filter((member) => member.roles?.includes(roleId)).length;

    if (members.length < 1000) return playerCount;

    const lastMemberId = members.at(-1)?.user?.id;
    if (!lastMemberId) {
      throw new Error("Discord member response is missing an ID");
    }
    after = lastMemberId;
  }
}

const getWhitelistedPlayerCount = unstable_cache(
  fetchWhitelistedPlayerCount,
  ["current-season-whitelisted-player-count", DISCORD_GUILD_ID],
  { revalidate: 300 },
);

export async function getCurrentSeasonWhitelistedPlayerCount() {
  if (!process.env.DISCORD_BOT_TOKEN || !DISCORD_GUILD_ID) return null;
  const roleId = (await getCurrentSeason())?.discord_role_id;
  return roleId ? getWhitelistedPlayerCount(roleId) : null;
}
