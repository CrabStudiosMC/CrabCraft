import { syncRoleTags } from "@crabcraft/db/queries/tags";
import type { Client, GuildMember } from "discord.js";
import Redis from "ioredis";
import config from "./config.js";
import mysql from "./database.js";
import { fetchGuildRoster } from "./discordMembershipSync.js";
import logger from "./logger.js";
import { syncTagGlyphs } from "./tagGlyphs.js";

const REFRESH_MS = 30_000;
const ROSTER_REFRESH_MS = 15 * 60_000;

export function startTagSync(client: Client, initialRoster?: Map<string, GuildMember>): void {
  const guildId = config.GUILD_ID;
  const redis = new Redis({
    host: config.REDIS_HOST, port: config.REDIS_PORT, password: config.REDIS_PASSWORD || undefined,
    maxRetriesPerRequest: 1, commandTimeout: 5_000,
  });
  let roster = initialRoster;
  let lastRequest = Date.now();
  let session = 0;
  let mappedRoles = new Set<string>();
  let pending = false;
  let running = false;

  const reconcile = async () => {
    const guild = client.guilds.cache.get(guildId);
    if (!guild?.available || !client.isReady()) return;
    // Never infer departures from the Discord.js cache or an incomplete fetch.
    if (!roster || roster.size !== guild.memberCount || Date.now() - lastRequest >= ROSTER_REFRESH_MS) {
      roster = undefined;
      if (Date.now() - lastRequest < REFRESH_MS) return;
      lastRequest = Date.now();
      const currentSession = session;
      const fetched = await fetchGuildRoster(guild);
      if (currentSession !== session) return;
      roster = fetched;
    }

    // A historical PostgreSQL player row can outlive their whitelist link.
    const links = await mysql.query<{ discord: string; uuid: string }[]>(
      "SELECT CAST(discord AS CHAR) AS discord, uuid FROM discordsrv_accounts",
    );
    if (!roster || roster.size !== guild.memberCount || !guild.available || !client.isReady()) return;
    const members = new Map<string, { minecraftUuid: string; roleIds: Set<string> }>();
    for (const { discord, uuid } of links) {
      const member = roster.get(discord);
      if (!member || member.user.bot) continue;
      members.set(discord, { minecraftUuid: uuid.toLowerCase(), roleIds: new Set(member.roles.cache.keys()) });
    }

    const { changed, roleIds } = await syncRoleTags(guildId, members);
    mappedRoles = new Set(roleIds);
    // Velocity also refreshes online players periodically if Redis is unavailable.
    await Promise.all(changed.map((uuid) => redis.publish("crabcraft:tags:invalidate", uuid)))
      .catch((error) => logger.warn(`Tag cache invalidation failed: ${error.message}`));
  };

  // Coalesce changes during an in-flight sync and always apply the latest state last.
  const enqueue = async () => {
    pending = true;
    if (running) return;
    running = true;
    while (pending) {
      pending = false;
      try {
        await reconcile();
      } catch (error) {
        logger.error("Discord tag synchronisation failed:", error);
      }
    }
    running = false;
  };

  client.on("guildMemberAdd", (member) => {
    if (member.guild.id !== guildId) return;
    roster?.set(member.id, member);
    void enqueue();
  });
  client.on("guildMemberRemove", (member) => {
    if (member.guild.id !== guildId) return;
    roster?.delete(member.id);
    void enqueue();
  });
  client.on("guildMemberUpdate", (before, after) => {
    if (after.guild.id !== guildId || after.user.bot) return;
    roster?.set(after.id, after);
    const previous = before.roles.cache;
    const current = after.roles.cache;
    for (const id of mappedRoles) {
      if (previous.has(id) !== current.has(id)) return void enqueue();
    }
  });
  client.on("roleDelete", (role) => {
    if (role.guild.id === guildId && mappedRoles.has(role.id)) void enqueue();
  });
  const refreshRoster = (shardId: number) => {
    if (client.guilds.cache.get(guildId)?.shardId !== shardId) return;
    session++;
    roster = undefined;
    void enqueue();
  };
  client.on("shardReady", refreshRoster);
  client.on("shardResume", refreshRoster);
  client.on("guildAvailable", (guild) => {
    if (guild.id === guildId) refreshRoster(guild.shardId);
  });

  // Catch website edits, relinks and missed events even when nobody is playing.
  const refresh = () => {
    void enqueue();
    void syncTagGlyphs(redis);
  };
  refresh();
  setInterval(refresh, REFRESH_MS);
}
