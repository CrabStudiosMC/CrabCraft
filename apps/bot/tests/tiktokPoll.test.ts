import { describe, expect, test } from "bun:test";
import { randomInt } from "node:crypto";
import type { StreamChannelPollCandidate } from "../src/utils/appDb.js";
import {
  checkTikTokPollTargets,
  MAX_TIKTOK_POLL_TARGETS,
  selectTikTokPollTargets,
  TIKTOK_POLL_CONCURRENCY,
} from "../src/utils/tiktokPoll.js";
import { singleFlight, withDeadline } from "../src/utils/streamPoll.js";

function candidate(
  id: number,
  discordUserId: string,
  playerRole: StreamChannelPollCandidate["player_role"],
  channelId = `creator_${id}`,
): StreamChannelPollCandidate {
  return {
    id,
    platform: "tiktok",
    channel_id: channelId,
    discord_user_id: discordUserId,
    display_name: null,
    player_role: playerRole,
    twitch_user_id: null,
    twitch_missing_since: null,
  };
}

describe("TikTok poll admission", () => {
  test("unverified, departed, and malformed rows never reach the connector", async () => {
    const channels = [
      candidate(1, "verified-member", "verified", "@verified.creator"),
      candidate(2, "oauth-only", "unverified"),
      candidate(3, "departed", "verified"),
      candidate(4, "malformed", "verified", "https://example.test/live"),
    ];
    const checked: string[] = [];
    const { page: admitted } = selectTikTokPollTargets(
      channels,
      new Set(["verified-member", "oauth-only", "malformed"]),
    );

    await checkTikTokPollTargets(admitted, async (username) => {
      checked.push(username);
      return false;
    });

    expect(admitted).toEqual([channels[0]]);
    expect(checked).toEqual(["@verified.creator"]);
  });

  test("caps connector work while retaining verified guild members", () => {
    const channels = Array.from(
      { length: MAX_TIKTOK_POLL_TARGETS + 10 },
      (_, index) => candidate(index, `member-${index}`, "verified"),
    );
    const memberIds = new Set(channels.map((channel) => channel.discord_user_id));

    const first = selectTikTokPollTargets(channels, memberIds);
    const second = selectTikTokPollTargets(channels, memberIds, 1);
    expect(first.page).toHaveLength(MAX_TIKTOK_POLL_TARGETS);
    expect([...first.page, ...second.page]).toEqual(channels);
    expect(second.eligible).toEqual(channels);
  });
});

test("TikTok checks never exceed the connector concurrency limit", async () => {
  const channels = Array.from(
    { length: MAX_TIKTOK_POLL_TARGETS },
    (_, index) => candidate(index, `member-${index}`, "verified"),
  );
  let active = 0;
  let peak = 0;

  const results = await checkTikTokPollTargets(channels, async () => {
    active++;
    peak = Math.max(peak, active);
    await Promise.resolve();
    active--;
    return true;
  });

  expect(results).toHaveLength(MAX_TIKTOK_POLL_TARGETS);
  expect(peak).toBe(TIKTOK_POLL_CONCURRENCY);
});

test("a failed TikTok lookup cannot mark a stream offline or cancel other checks", async () => {
  const channels = Array.from({ length: 3 }, () =>
    candidate(randomInt(1_000_000), crypto.randomUUID(), "verified"),
  );
  const results = await checkTikTokPollTargets(channels, async (username) => {
    if (username === channels[0].channel_id) throw new Error("Timed out");
    return username === channels[1].channel_id;
  });
  expect(results.map((result) => result.isLive)).toEqual([null, true, false]);
});

test("single-flight rejects overlap and permits the next poll", async () => {
  let release!: () => void;
  const gate = new Promise<void>((resolve) => {
    release = resolve;
  });
  let calls = 0;
  const run = singleFlight(async () => {
    calls++;
    await gate;
  });

  const first = run();
  expect(await run()).toBe(false);
  release();
  expect(await first).toBe(true);
  expect(await run()).toBe(true);
  expect(calls).toBe(2);
});

test("TikTok checks have an application-level deadline", async () => {
  const never = new Promise<boolean>(() => {});

  await expect(withDeadline(never, 1)).rejects.toThrow(
    "Stream check timed out",
  );
});
