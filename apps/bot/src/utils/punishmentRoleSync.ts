import type { Client } from "discord.js";
import * as appDb from "./appDb.js";
import config from "./config.js";
import { assertAutomatedRole } from "./discordAccess.js";
import { PUNISHMENT_ROLE_SYNC_INTERVAL_MS } from "./constants.js";
import logger from "./logger.js";
import {
  normalizeMinecraftUuidKey,
  planPunishmentRoleChanges,
} from "./punishmentRoleSyncPlan.js";

export function startPunishmentRoleSync(client: Client, rosterLoaded: boolean): void {
  const guild = client.guilds.cache.get(config.GUILD_ID);
  if (!guild) {
    logger.error("Punishment role sync: configured guild not found");
    return;
  }

  const roleId = config.PUNISHED_ROLE_ID;
  const holders = new Set<string>();
  let holdersLoaded = false;
  const expiryTimers = new Map<string, ReturnType<typeof setTimeout>>();

  const reconcile = async (uuidKeys?: string[]) => {
    const role = guild.roles.cache.get(roleId);
    if (!role) throw new Error("Configured punishment role not found");

    // Usually populated by the membership reconciliation at startup. Retry
    // after a failed roster fetch before making any role changes.
    if (!rosterLoaded) {
      await guild.members.fetch();
      rosterLoaded = true;
    }
    // role.members filters the entire guild cache. Seed once, then track
    // changes via gateway events and successful writes.
    if (!holdersLoaded) {
      for (const id of role.members.keys()) holders.add(id);
      holdersLoaded = true;
    }

    const accounts = await appDb.getPunishmentRoleSyncAccounts(uuidKeys);
    const punished = new Set<string>();
    const affectedHolders = new Set<string>();
    const expiring = new Map<string, number>();
    for (const { discordId, punishedUuid, remainingMs } of accounts) {
      if (holders.has(discordId)) affectedHolders.add(discordId);
      if (!punishedUuid) continue;
      punished.add(punishedUuid);
      if (remainingMs !== null && remainingMs < PUNISHMENT_ROLE_SYNC_INTERVAL_MS) {
        expiring.set(punishedUuid, Math.min(remainingMs, expiring.get(punishedUuid) ?? Infinity));
      }
    }

    // Expiry does not emit a notification. Recheck just the affected account
    // at its next expiry, using the remaining time reported by PostgreSQL.
    for (const [uuid, delay] of expiring) {
      clearTimeout(expiryTimers.get(uuid));
      expiryTimers.set(uuid, setTimeout(() => {
        expiryTimers.delete(uuid);
        void enqueue(uuid);
      }, Math.ceil(delay)));
    }

    const plan = planPunishmentRoleChanges(accounts, punished, uuidKeys ? affectedHolders : holders);
    if (plan.add.length || plan.remove.length) await assertAutomatedRole(guild, roleId);
    for (const action of ["add", "remove"] as const) {
      for (const id of plan[action]) {
        const member = guild.members.cache.get(id);
        if (!member) continue;
        try {
          await member.roles[action](roleId, "Minecraft ban/mute role sync");
          if (action === "add") holders.add(id);
          else holders.delete(id);
        } catch (error) {
          logger.error(`Punishment role sync: failed to ${action} role for ${id}:`, error);
        }
      }
    }
  };

  // Batch changes that arrive during a query or a rate-limited Discord write.
  // A reconnect or scheduled reconciliation supersedes all pending UUIDs.
  const changed = new Set<string>();
  let full = false;
  let running = false;
  const enqueue = async (uuid?: string) => {
    if (uuid) changed.add(normalizeMinecraftUuidKey(uuid));
    else full = true;
    if (running) return;

    running = true;
    while (full || changed.size) {
      const keys = full ? undefined : Array.from(changed);
      full = false;
      changed.clear();
      try {
        await reconcile(keys);
      } catch (error) {
        logger.error("Punishment role sync failed:", error);
      }
    }
    running = false;
  };

  client.on("guildMemberAdd", (member) => {
    if (member.guild.id === guild.id && member.roles.cache.has(roleId)) holders.add(member.id);
  });
  client.on("guildMemberRemove", (member) => {
    if (member.guild.id === guild.id) holders.delete(member.id);
  });
  client.on("guildMemberUpdate", (before, after) => {
    if (after.guild.id !== guild.id) return;
    const hasRole = after.roles.cache.has(roleId);
    if (hasRole === before.roles.cache.has(roleId)) return;
    if (hasRole) holders.add(after.id);
    else holders.delete(after.id);
  });

  void appDb.listenForPunishments(enqueue, enqueue).catch((error) => {
    logger.error("Punishment notifications unavailable, using periodic reconciliation:", error);
    void enqueue();
  });
  setInterval(() => void enqueue(), PUNISHMENT_ROLE_SYNC_INTERVAL_MS);
}
