import { afterEach, expect, spyOn, test } from "bun:test";
import { randomBytes, randomInt, randomUUID } from "node:crypto";
import type { Guild } from "discord.js";
import type { StreamChannel } from "../src/utils/appDb.js";
import { createLiveRoleSync } from "../src/utils/streamPoll.js";
import { createYouTubePoll } from "../src/utils/youtubePoll.js";

const originalFetch = globalThis.fetch;
afterEach(() => { globalThis.fetch = originalFetch; });

function channel(): StreamChannel {
  return {
    id: randomInt(1_000_000),
    platform: "youtube",
    channel_id: `UC${randomBytes(16).toString("base64url")}`,
    display_name: null,
    discord_user_id: randomUUID(),
  };
}

test("YouTube detects existing streams, follows scheduled starts and retries failed batches", async () => {
  const row = channel();
  const [first, next, upload] = Array.from({ length: 3 }, () => randomBytes(8).toString("base64url"));
  const feed = [first, next, upload].map((id) => `<yt:videoId>${id}</yt:videoId>`).join("");
  const video = (id: string, liveBroadcastContent: string) => ({ id, snippet: { liveBroadcastContent } });
  const requests = spyOn(globalThis, "fetch")
    .mockRejectedValue(new Error("Unexpected request"))
    .mockResolvedValueOnce(new Response(`<feed>${feed}</feed>`))
    .mockResolvedValueOnce(new Response(null, { status: 503 }))
    .mockResolvedValueOnce(Response.json({ items: [
      video(first, "live"), video(next, "upcoming"), video(upload, "none"),
    ] }))
    .mockResolvedValueOnce(new Response("<feed></feed>"))
    .mockResolvedValueOnce(Response.json({ items: [video(first, "none"), video(next, "live")] }))
    .mockResolvedValueOnce(new Response(null, { status: 403 }))
    .mockResolvedValueOnce(Response.json({ items: [] }));

  const poll = createYouTubePoll(randomUUID());
  expect((await poll([row], true)).live.has(row.id)).toBe(false);
  expect((await poll([row], false)).live.get(row.id)).toBe(true);
  expect((await poll([row], true)).live.get(row.id)).toBe(true);
  expect(new URL(String(requests.mock.calls[4][0])).searchParams.get("id")).toBe([first, next].join(","));
  expect((await poll([row], false)).live.get(row.id)).toBe(true);
  expect((await poll([row], false)).live.get(row.id)).toBe(false);
  await poll([row], false);
  expect(requests).toHaveBeenCalledTimes(7);
});

test("YouTube only drops an untraceable account, never a broken feed or failed lookup", async () => {
  const row = channel();
  const handle = { ...row, channel_id: `@${randomBytes(8).toString("hex")}` };
  const poll = createYouTubePoll(randomUUID());
  spyOn(globalThis, "fetch")
    .mockRejectedValue(new Error("Unexpected request"))
    .mockResolvedValueOnce(new Response(null, { status: 404 }))
    .mockResolvedValueOnce(Response.json({ items: [{ id: row.channel_id }] }))
    .mockResolvedValueOnce(new Response(null, { status: 429 }))
    .mockResolvedValueOnce(Response.json({ items: null, pageInfo: { totalResults: 0 } }))
    .mockResolvedValueOnce(Response.json({ items: [], pageInfo: { totalResults: 0 } }))
    .mockResolvedValueOnce(new Response(null, { status: 404 }))
    .mockResolvedValueOnce(new Response(null, { status: 404 }));
  expect((await poll([row], true)).missing.size).toBe(0);
  expect((await poll([handle], true)).missing.size).toBe(0);
  expect((await poll([handle], true)).missing.size).toBe(0);
  expect((await poll([handle], true)).missing.has(handle.channel_id)).toBe(true);
  expect((await poll([handle], true)).missing.has(handle.channel_id)).toBe(true);
});

test("role sync waits for offline evidence, retries Discord failures and clears former owners", async () => {
  const first = channel();
  const second = { ...first, platform: "twitch" as const, id: first.id + 1 };
  const owner = first.discord_user_id;
  const role = randomUUID();
  const cache = new Set([role]);
  let fail = true;
  const roles = {
    cache,
    add: async () => {
      if (fail) throw new Error("Temporary failure");
      cache.add(role);
    },
    remove: async () => { cache.delete(role); },
  };
  const members = { cache: new Map([[owner, { roles }]]) };
  const sync = createLiveRoleSync({ members } as unknown as Guild, role);
  const links = [first, second];

  await sync(links, new Map([[first.id, false]]));
  expect(cache.has(role)).toBe(true);
  await sync(links, new Map([[second.id, false]]));
  expect(cache.has(role)).toBe(false);
  await sync(links, new Map([[second.id, true]]));
  expect(cache.has(role)).toBe(false);
  fail = false;
  await sync(links, new Map());
  expect(cache.has(role)).toBe(true);
  await sync(links, new Map([[first.id, true], [second.id, false]]));
  expect(cache.has(role)).toBe(true);
  await sync([{ ...first, discord_user_id: randomUUID() }], new Map());
  expect(cache.has(role)).toBe(false);
});
