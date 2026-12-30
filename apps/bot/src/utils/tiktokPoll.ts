import type { StreamChannelPollCandidate } from "./appDb.js";
import logger from "./logger.js";
import { selectPollPage, withDeadline } from "./streamPoll.js";

export const MAX_TIKTOK_POLL_TARGETS = 25;
export const TIKTOK_POLL_CONCURRENCY = 5;
export const TIKTOK_REQUEST_TIMEOUT_MS = 10_000;

const TIKTOK_USERNAME_PATTERN = /^@?[A-Za-z0-9._]{2,24}$/;
const RETRY_DELAYS_MS = [0, 4, 8, 16, 30].map((minutes) => minutes * 60_000);

export function selectTikTokPollTargets(
  candidates: ReadonlyArray<StreamChannelPollCandidate>,
  guildMemberIds: Pick<ReadonlySet<string>, "has">,
  round = 0,
) {
  const eligible = new Map<string, StreamChannelPollCandidate>();
  for (const candidate of candidates) {
    if (
      candidate.player_role === "unverified" ||
      !guildMemberIds.has(candidate.discord_user_id) ||
      !TIKTOK_USERNAME_PATTERN.test(candidate.channel_id)
    ) continue;

    const handle = candidate.channel_id.replace(/^@/, "").toLowerCase();
    if (!eligible.has(handle)) eligible.set(handle, candidate);
  }
  return selectPollPage([...eligible.values()], MAX_TIKTOK_POLL_TARGETS, round);
}

interface TikTokPollResult {
  channel: StreamChannelPollCandidate;
  isLive: boolean | null;
}

export async function checkTikTokPollTargets(
  targets: ReadonlyArray<StreamChannelPollCandidate>,
  check: (username: string) => Promise<boolean>,
): Promise<TikTokPollResult[]> {
  const results = new Array<TikTokPollResult>(targets.length);
  let nextIndex = 0;

  async function worker(): Promise<void> {
    while (nextIndex < targets.length) {
      const index = nextIndex++;
      const channel = targets[index];
      try {
        results[index] = { channel, isLive: await check(channel.channel_id) };
      } catch {
        // A failed lookup gives us no evidence that a live stream ended.
        results[index] = { channel, isLive: null };
      }
    }
  }

  const workerCount = Math.min(TIKTOK_POLL_CONCURRENCY, targets.length);
  await Promise.all(Array.from({ length: workerCount }, () => worker()));
  return results;
}

async function checkTikTokLive(username: string): Promise<boolean> {
  const { TikTokLiveConnection } = await import("tiktok-live-connector");
  const connection = new TikTokLiveConnection(username, {
    webClientOptions: {
      signal: AbortSignal.timeout(TIKTOK_REQUEST_TIMEOUT_MS),
      retry: { limit: 0 },
    },
  } as ConstructorParameters<typeof TikTokLiveConnection>[1]);
  return withDeadline(connection.fetchIsLive(), TIKTOK_REQUEST_TIMEOUT_MS);
}

export function createTikTokPoll() {
  const failures = new Map<number, { count: number; retryAt: number }>();

  return async (
    channels: StreamChannelPollCandidate[],
    now: number,
    eligible: StreamChannelPollCandidate[] = channels,
  ): Promise<Map<number, boolean>> => {
    if (failures.size) {
      const ids = new Set(eligible.map((channel) => channel.id));
      for (const id of failures.keys()) {
        if (!ids.has(id)) failures.delete(id);
      }
    }

    const due = channels.filter(({ id }) => (failures.get(id)?.retryAt ?? 0) <= now);
    const checks = await checkTikTokPollTargets(due, checkTikTokLive);
    const statuses = new Map<number, boolean>();
    for (const { channel: { id }, isLive } of checks) {
      if (isLive === null) {
        const count = (failures.get(id)?.count ?? 0) + 1;
        const delay = RETRY_DELAYS_MS[Math.min(count, RETRY_DELAYS_MS.length) - 1];
        failures.set(id, { count, retryAt: now + delay });
      } else {
        failures.delete(id);
        statuses.set(id, isLive);
      }
    }

    const failed = checks.length - statuses.size;
    if (failed) logger.warn(`TikTok live checks failed for ${failed} of ${checks.length} channels`);
    return statuses;
  };
}
