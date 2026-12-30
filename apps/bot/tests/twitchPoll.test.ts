import { afterEach, describe, expect, spyOn, test } from "bun:test";
import { randomInt } from "node:crypto";
import type { StreamChannelPollCandidate } from "../src/utils/appDb.js";
import {
  MAX_TWITCH_POLL_TARGETS,
  selectTwitchPollTargets,
  createTwitchPoll,
} from "../src/utils/twitchPoll.js";

function candidate(
  id: number,
  discordUserId: string,
  playerRole: StreamChannelPollCandidate["player_role"],
  channelId = `creator_${id}`,
): StreamChannelPollCandidate {
  return {
    id,
    platform: "twitch",
    channel_id: channelId,
    discord_user_id: discordUserId,
    display_name: null,
    player_role: playerRole,
    twitch_user_id: null,
    twitch_missing_since: null,
  };
}

const originalFetch = globalThis.fetch;
afterEach(() => { globalThis.fetch = originalFetch; });

function mockHelix() {
  return spyOn(globalThis, "fetch")
    .mockRejectedValue(new Error("Unexpected request"))
    .mockResolvedValueOnce(Response.json({ access_token: crypto.randomUUID(), expires_in: 3600 }));
}

describe("Twitch poll admission", () => {
  test("unverified, departed, malformed, and duplicate rows never reach Helix", () => {
    const channels = [
      candidate(1, "verified-member", "verified", "Real_Creator"),
      candidate(2, "oauth-only", "unverified", "oauth_creator"),
      candidate(3, "departed", "verified", "departed_creator"),
      candidate(4, "malformed", "verified", "not-a-login"),
      candidate(5, "duplicate", "verified", "real_creator"),
    ];

    const { page: admitted } = selectTwitchPollTargets(
      channels,
      new Set([
        "verified-member",
        "oauth-only",
        "malformed",
        "duplicate",
      ]),
    );

    expect(admitted).toEqual([channels[0]]);
    expect(admitted.map((row) => row.channel_id.toLowerCase())).toEqual(["real_creator"]);
  });

  test("caps each cycle to one stream request of 100 verified members and rotates pages", async () => {
    const channels = Array.from(
      { length: MAX_TWITCH_POLL_TARGETS + 20 },
      (_, index) => candidate(index, `member-${index}`, "verified"),
    );
    const memberIds = new Set(channels.map((channel) => channel.discord_user_id));
    const { page: admitted } = selectTwitchPollTargets(channels, memberIds);
    const second = selectTwitchPollTargets(channels, memberIds, 1);
    expect(admitted).toHaveLength(MAX_TWITCH_POLL_TARGETS);
    expect([...admitted, ...second.page]).toEqual(channels);
    expect(second.eligible).toEqual(channels);

    const accounts = admitted.map((row) => ({ id: crypto.randomUUID(), login: row.channel_id }));
    const requests = mockHelix().mockResolvedValueOnce(Response.json({ data: accounts }))
      .mockResolvedValueOnce(Response.json({ data: [] }));
    await createTwitchPoll(crypto.randomUUID(), crypto.randomUUID())(admitted, Date.now());
    expect(requests).toHaveBeenCalledTimes(3);
    const streams = new URL(String(requests.mock.calls[2][0]));
    expect(streams.pathname).toBe("/helix/streams");
    expect(streams.searchParams.getAll("user_id")).toEqual(accounts.map(({ id }) => id));
  });

  test("retains moderator-managed verified Twitch logins", () => {
    const channel = candidate(1, "member", "moderator", "valid_login");

    expect(selectTwitchPollTargets([channel], new Set(["member"])).page).toEqual([
      channel,
    ]);
  });
});

const day = 24 * 60 * 60 * 1000;

test("Twitch requires two successful misses a day apart, even across a restart", async () => {
  const now = Date.now();
  const row = candidate(randomInt(1_000_000), crypto.randomUUID(), "verified");
  const requests = mockHelix().mockResolvedValueOnce(Response.json({ data: [] }));
  const poll = createTwitchPoll(crypto.randomUUID(), crypto.randomUUID());
  const first = await poll([row], now);
  expect(first.missing.size).toBe(0);
  expect(first.changes.get(row.id)?.twitch_missing_since).toBe(now);

  Object.assign(row, first.changes.get(row.id));
  const restarted = createTwitchPoll(crypto.randomUUID(), crypto.randomUUID());
  expect((await restarted([row], now + day - 1)).missing.size).toBe(0);
  expect(requests).toHaveBeenCalledTimes(2);

  requests.mockResolvedValueOnce(Response.json({ access_token: crypto.randomUUID(), expires_in: 3600 }))
    .mockResolvedValueOnce(new Response(null, { status: 429 }))
    .mockResolvedValueOnce(Response.json({ data: [] }));
  expect((await restarted([row], now + day)).missing.size).toBe(0);
  expect((await restarted([row], now + day + 60_000)).missing.has(row.channel_id)).toBe(true);
});

test("Twitch recovery clears the miss and only a matching account ID proves a rename", async () => {
  const now = Date.now();
  const row = candidate(randomInt(1_000_000), crypto.randomUUID(), "verified");
  row.twitch_missing_since = now - day;
  const id = crypto.randomUUID();
  const requests = mockHelix()
    .mockResolvedValueOnce(Response.json({ data: [{ id, login: row.channel_id }] }))
    .mockResolvedValueOnce(Response.json({ data: [] }))
    .mockResolvedValueOnce(new Response(null, { status: 503 }))
    .mockResolvedValueOnce(Response.json({ data: [{
      user_id: id, user_login: crypto.randomUUID().slice(0, 8), type: "live",
    }] }));
  const poll = createTwitchPoll(crypto.randomUUID(), crypto.randomUUID());
  const recovered = await poll([row], now);
  expect(recovered.changes.get(row.id)).toEqual({ twitch_user_id: id, twitch_missing_since: null });
  expect(recovered.live.get(row.id)).toBe(false);
  expect(recovered.missing.size).toBe(0);
  Object.assign(row, recovered.changes.get(row.id));
  const failed = await poll([row], now + 60_000);
  expect(failed.live.has(row.id)).toBe(false);
  expect(failed.missing.size).toBe(0);
  expect((await poll([row], now + 120_000)).missing.has(row.channel_id)).toBe(true);
  expect(requests).toHaveBeenCalledTimes(5);
});
