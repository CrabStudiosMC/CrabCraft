import type { StreamChannel } from "./appDb.js";
import logger from "./logger.js";

const REQUEST_TIMEOUT_MS = 10_000;
const ACCOUNT_CHECK_MS = 24 * 60 * 60 * 1000;
const FEED_CONCURRENCY = 5;
const VIDEO_BATCH_SIZE = 50;
const CHANNEL_ID = /^UC[\w-]{22}$/;

type VideoStatus = "live" | "upcoming" | "none" | "unknown";

interface YouTubeChannel {
  id?: string;
  checkAccountAt?: number;
  lastFeedCheck?: number;
  videos?: Map<string, VideoStatus>;
}

interface Video {
  id: string;
  snippet?: { liveBroadcastContent?: string };
  liveStreamingDetails?: { actualEndTime?: string };
}

async function lookupChannel(input: string, key: string, signal: AbortSignal): Promise<string | null> {
  const filter = CHANNEL_ID.test(input) ? "id" : "forHandle";
  const params = new URLSearchParams({ part: "id", [filter]: input });
  const res = await fetch(`https://youtube.googleapis.com/youtube/v3/channels?${params}`, {
    headers: { "x-goog-api-key": key },
    signal,
  });
  if (res.status === 404) {
    // A missing API endpoint alone is not evidence that the account has gone.
    const path = filter === "id" ? `channel/${input}` : `@${encodeURIComponent(input.replace(/^@/, ""))}`;
    const page = await fetch(`https://www.youtube.com/${path}`, { method: "HEAD", signal });
    if (page.status === 404) return null;
  }
  if (!res.ok) throw new Error(`Channel lookup HTTP ${res.status}`);

  const data = await res.json() as {
    items?: Array<{ id: string }>;
    pageInfo?: { totalResults: number };
  };
  const id = data.items?.[0]?.id;
  if (id && CHANNEL_ID.test(id)) return id;
  if (
    data.pageInfo?.totalResults === 0 &&
    (data.items === undefined || (Array.isArray(data.items) && data.items.length === 0))
  ) {
    return null;
  }
  throw new Error("Invalid channel lookup");
}

async function refreshFeed(
  input: string,
  channel: YouTubeChannel,
  key: string,
  deadline: AbortSignal,
): Promise<boolean> {
  const signal = AbortSignal.any([deadline, AbortSignal.timeout(REQUEST_TIMEOUT_MS)]);
  if (CHANNEL_ID.test(input)) {
    channel.id = input;
  } else if (!channel.id || Date.now() >= (channel.checkAccountAt ?? 0)) {
    const resolved = await lookupChannel(input, key, signal);
    // Never silently follow a recycled handle to a different creator.
    if (!resolved || (channel.id && channel.id !== resolved)) return false;
    channel.id = resolved;
    channel.checkAccountAt = Date.now() + ACCOUNT_CHECK_MS;
  }

  const url = `https://www.youtube.com/feeds/videos.xml?channel_id=${channel.id}`;
  const res = await fetch(url, { signal });
  // A valid account can have a missing feed. Avoid spending API quota on every retry.
  if (res.status === 404 && Date.now() >= (channel.checkAccountAt ?? 0)) {
    if (!(await lookupChannel(channel.id, key, signal))) return false;
    channel.checkAccountAt = Date.now() + ACCOUNT_CHECK_MS;
  }
  if (!res.ok) throw new Error(`Feed HTTP ${res.status}`);
  channel.videos = parseFeed(await res.text(), channel.videos);
  return true;
}

function parseFeed(xml: string, previous = new Map<string, VideoStatus>()) {
  if (!xml.includes("<feed") || !xml.includes("</feed>")) throw new Error("Invalid feed");

  const videos = new Map<string, VideoStatus>();
  for (const [, id] of xml.matchAll(/<yt:videoId>([\w-]+)<\/yt:videoId>/g)) {
    videos.set(id, previous.get(id) ?? "unknown");
  }
  // A long-running or scheduled stream can fall out of the recent uploads feed.
  for (const [id, status] of previous) {
    if (status === "live" || status === "upcoming") videos.set(id, status);
  }
  return videos;
}

async function checkVideos(ids: string[], key: string): Promise<Map<string, VideoStatus>> {
  const results = new Map<string, VideoStatus>();
  const signal = AbortSignal.timeout(REQUEST_TIMEOUT_MS);
  for (let start = 0; start < ids.length; start += VIDEO_BATCH_SIZE) {
    if (signal.aborted) break;
    const batch = ids.slice(start, start + VIDEO_BATCH_SIZE);
    const params = new URLSearchParams({
      part: "snippet,liveStreamingDetails",
      fields: "items(id,snippet/liveBroadcastContent,liveStreamingDetails/actualEndTime)",
      id: batch.join(","),
    });
    try {
      const res = await fetch(`https://youtube.googleapis.com/youtube/v3/videos?${params}`, {
        headers: { "x-goog-api-key": key },
        signal,
      });
      if (!res.ok) throw new Error(`Video lookup HTTP ${res.status}`);
      const data = await res.json() as { items?: Video[] };
      if (!Array.isArray(data.items) || data.items.some((item) => !batch.includes(item.id))) {
        throw new Error("Invalid video list");
      }

      // Only a successful response can tell us a video has become inaccessible.
      const items = new Map(data.items.map((item) => [item.id, item]));
      for (const id of batch) {
        const video = items.get(id);
        const state = video?.snippet?.liveBroadcastContent;
        if (!video || video.liveStreamingDetails?.actualEndTime) results.set(id, "none");
        else if (state === "live" || state === "upcoming" || state === "none") results.set(id, state);
      }
    } catch (error) {
      logger.warn(`YouTube video check failed (${error})`);
    }
  }
  return results;
}

export function createYouTubePoll(key: string) {
  const feeds = new Map<string, YouTubeChannel>();

  return async (channels: StreamChannel[], refresh: boolean) => {
    const inputs = new Set(channels.map((channel) => channel.channel_id));
    for (const input of feeds.keys()) {
      if (!inputs.has(input)) feeds.delete(input);
    }

    const missing = new Set<string>();
    // Prioritise feeds that missed the previous poll's deadline.
    const pending = [...inputs]
      .filter((input) => refresh || !feeds.has(input))
      .sort((a, b) => (feeds.get(a)?.lastFeedCheck ?? 0) - (feeds.get(b)?.lastFeedCheck ?? 0));
    const deadline = AbortSignal.timeout(30_000);
    for (let start = 0; start < pending.length; start += FEED_CONCURRENCY) {
      if (deadline.aborted) break;
      await Promise.all(pending.slice(start, start + FEED_CONCURRENCY).map(async (input) => {
        const channel: YouTubeChannel = feeds.get(input) ?? {};
        channel.lastFeedCheck = Date.now();
        feeds.set(input, channel);
        try {
          if (!await refreshFeed(input, channel, key, deadline)) {
            missing.add(input);
            feeds.delete(input);
          }
        } catch (error) {
          logger.warn(`YouTube feed check failed for ${input} (${error})`);
        }
      }));
    }

    const ids = new Set<string>();
    for (const channel of feeds.values()) {
      for (const [id, status] of channel.videos ?? []) {
        if (status !== "none") ids.add(id);
      }
    }

    const results = await checkVideos([...ids], key);
    const live = new Map<number, boolean>();
    for (const channel of channels) {
      const videos = feeds.get(channel.channel_id)?.videos;
      if (!videos) continue;
      for (const id of videos.keys()) {
        const status = results.get(id);
        if (status) videos.set(id, status);
      }
      const states = [...videos.values()];
      if (states.includes("live")) live.set(channel.id, true);
      else if (!states.includes("unknown")) live.set(channel.id, false);
    }
    return { live, missing };
  };
}
