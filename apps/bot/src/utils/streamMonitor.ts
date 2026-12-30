import type { Client } from "discord.js";
import logger from "./logger.js";
import config from "./config.js";
import { assertAutomatedRole } from "./discordAccess.js";
import {
  getStreamChannelPollCandidates,
  removeStreamChannel,
  updateTwitchAccount,
} from "./appDb.js";
import { STREAM_DISCOVERY_ROUNDS, STREAM_POLL_MS } from "./constants.js";
import { createLiveRoleSync, singleFlight } from "./streamPoll.js";
import { createTikTokPoll, selectTikTokPollTargets } from "./tiktokPoll.js";
import { createTwitchPoll, selectTwitchPollTargets } from "./twitchPoll.js";
import { createYouTubePoll } from "./youtubePoll.js";

export async function initStreamMonitor(client: Client): Promise<void> {
  if (!config.LIVE_ROLE_ID) {
    logger.info("LIVE_ROLE_ID not set, stream monitor disabled");
    return;
  }

  const guild = client.guilds.cache.get(config.GUILD_ID);
  if (!guild) {
    logger.error("Stream monitor: configured guild not found");
    return;
  }

  const youtubeEnabled = !!config.YOUTUBE_API_KEY;
  const twitchEnabled = !!(config.TWITCH_CLIENT_ID && config.TWITCH_CLIENT_SECRET);
  if (!youtubeEnabled) logger.info("YOUTUBE_API_KEY not set, YouTube monitoring disabled");
  if (!twitchEnabled) logger.info("Twitch credentials not set, Twitch monitoring disabled");

  const pollYouTube = createYouTubePoll(config.YOUTUBE_API_KEY);
  const pollTwitch = createTwitchPoll(config.TWITCH_CLIENT_ID, config.TWITCH_CLIENT_SECRET);
  const pollTikTok = createTikTokPoll();
  const syncRoles = createLiveRoleSync(guild, config.LIVE_ROLE_ID);
  let round = 0;

  const poll = singleFlight(async () => {
    if (!client.isReady() || !guild.available) return;
    const candidates = await getStreamChannelPollCandidates();
    const members = guild.members.cache;
    const discovery = round % STREAM_DISCOVERY_ROUNDS === 0;
    const youtube = candidates.filter((row) =>
      youtubeEnabled && row.platform === "youtube" && members.has(row.discord_user_id),
    );
    const twitch = selectTwitchPollTargets(
      candidates.filter((row) => twitchEnabled && row.platform === "twitch"),
      members,
      round,
    );
    const tiktok = selectTikTokPollTargets(
      candidates.filter((row) => row.platform === "tiktok"),
      members,
      Math.floor(round / STREAM_DISCOVERY_ROUNDS),
    );
    round++;

    const now = Date.now();
    const [yt, tw, tt] = await Promise.all([
      pollYouTube(youtube, discovery),
      pollTwitch(twitch.page, now, twitch.eligible),
      pollTikTok(discovery ? tiktok.page : [], now, tiktok.eligible),
    ]);

    const updates = new Map([...yt.live, ...tw.live, ...tt]);
    for (const channel of [...youtube, ...twitch.page]) {
      const missing = channel.platform === "youtube" ? yt.missing : tw.missing;
      try {
        if (!missing.has(channel.channel_id)) {
          const change = tw.changes.get(channel.id);
          if (change) await updateTwitchAccount(channel, change);
          continue;
        }
        // The moderator may have reassigned or re-added this channel during the lookup.
        if (await removeStreamChannel(channel.platform, channel.channel_id, channel)) {
          updates.set(channel.id, false);
          logger.info(`Removed unavailable ${channel.platform} link ${channel.channel_id}`);
        }
      } catch (error) {
        logger.error(`Failed to update stream link ${channel.id}: ${error}`);
      }
    }

    await assertAutomatedRole(guild, config.LIVE_ROLE_ID);
    await syncRoles([...youtube, ...twitch.eligible, ...tiktok.eligible], updates);
  });

  const run = async () => {
    try {
      if (!await poll()) logger.warn("Skipped overlapping stream poll");
    } catch (error) {
      logger.error(`Stream poll failed: ${error}`);
    }
  };

  setInterval(run, STREAM_POLL_MS);
  await run();
}
