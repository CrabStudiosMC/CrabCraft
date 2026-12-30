import type { Guild } from "discord.js";
import type { StreamChannel } from "./appDb.js";
import logger from "./logger.js";

/** Reconcile one role per member. A channel without a result cannot justify a removal. */
export function createLiveRoleSync(guild: Guild, roleId: string) {
  let previous = new Map<number, { owner: string; live: boolean }>();
  const managed = new Set<string>();

  return async (channels: StreamChannel[], updates: Map<number, boolean>) => {
    const current = new Map<number, { owner: string; live: boolean }>();
    const targets = new Map<string, boolean | undefined>();

    for (const { id, discord_user_id: owner } of channels) {
      const last = previous.get(id);
      const live = updates.get(id) ?? (last?.owner === owner ? last.live : undefined);
      if (live !== undefined) current.set(id, { owner, live });
      // Live wins over unknown, and every channel must be offline to remove the role.
      if (!targets.has(owner) || live || (live === undefined && targets.get(owner) === false)) {
        targets.set(owner, live);
      }
      managed.add(owner);
    }
    previous = current;

    // Include former owners until Discord confirms removal, including after an unlink.
    for (const owner of managed) {
      const member = guild.members.cache.get(owner);
      const live = targets.has(owner) ? targets.get(owner) : false;
      if (live === undefined) continue;

      if (member && member.roles.cache.has(roleId) !== live) {
        const action = live ? "add" : "remove";
        try {
          await member.roles[action](roleId, live ? "Stream went live" : "Stream went offline");
          logger.info(`Live role ${action} succeeded for ${owner}`);
        } catch (error) {
          logger.error(`Failed to ${action} live role for ${owner}: ${error}`);
          continue;
        }
      }
      if (!targets.has(owner)) managed.delete(owner);
    }
  };
}

/** Rotate through all eligible channels without exceeding the per-poll cap. */
export function selectPollPage<T>(eligible: T[], limit: number, round: number) {
  if (eligible.length <= limit) return { eligible, page: eligible };
  const start = (round % Math.ceil(eligible.length / limit)) * limit;
  return { eligible, page: eligible.slice(start, start + limit) };
}

export async function withDeadline<T>(
  task: Promise<T>,
  timeoutMs: number,
): Promise<T> {
  let timeout: ReturnType<typeof setTimeout> | undefined;
  try {
    return await Promise.race([
      task,
      new Promise<never>((_, reject) => {
        timeout = setTimeout(
          () => reject(new Error("Stream check timed out")),
          timeoutMs,
        );
      }),
    ]);
  } finally {
    if (timeout) clearTimeout(timeout);
  }
}

export function singleFlight<TArgs extends unknown[]>(
  task: (...args: TArgs) => Promise<void>,
): (...args: TArgs) => Promise<boolean> {
  let running = false;

  return async (...args: TArgs): Promise<boolean> => {
    if (running) return false;
    running = true;
    try {
      await task(...args);
      return true;
    } finally {
      running = false;
    }
  };
}
