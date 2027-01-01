import type { StreamChannelPollCandidate } from "./appDb.js";
import logger from "./logger.js";
import { selectPollPage } from "./streamPoll.js";

export const MAX_TWITCH_POLL_TARGETS = 100;
export const TWITCH_REQUEST_TIMEOUT_MS = 10_000;

const TWITCH_LOGIN_PATTERN = /^[A-Za-z0-9_]{4,25}$/;
const ACCOUNT_CHECK_MS = 24 * 60 * 60 * 1000;

export function selectTwitchPollTargets(
  candidates: ReadonlyArray<StreamChannelPollCandidate>,
  guildMemberIds: Pick<ReadonlySet<string>, "has">,
  round = 0,
) {
  const selected = new Map<string, StreamChannelPollCandidate>();

  for (const candidate of candidates) {
    const login = candidate.channel_id.toLowerCase();
    if (
      candidate.player_role === "unverified" ||
      !guildMemberIds.has(candidate.discord_user_id) ||
      !TWITCH_LOGIN_PATTERN.test(candidate.channel_id) ||
      selected.has(login)
    ) {
      continue;
    }

    selected.set(login, candidate);
  }

  return selectPollPage([...selected.values()], MAX_TWITCH_POLL_TARGETS, round);
}

type TwitchAccount = Pick<StreamChannelPollCandidate, "twitch_user_id" | "twitch_missing_since">;

export function createTwitchPoll(clientId: string, clientSecret: string) {
  const nextCheck = new Map<number, number>();
  let token = "";
  let expiresAt = 0;

  async function refreshToken(now: number) {
    const res = await fetch("https://id.twitch.tv/oauth2/token", {
      method: "POST",
      body: new URLSearchParams({
        client_id: clientId,
        client_secret: clientSecret,
        grant_type: "client_credentials",
      }),
      signal: AbortSignal.timeout(TWITCH_REQUEST_TIMEOUT_MS),
    });
    if (!res.ok) throw new Error(`Twitch auth HTTP ${res.status}`);
    const auth = await res.json() as { access_token: string; expires_in: number };
    if (typeof auth.access_token !== "string" || !auth.access_token || !Number.isFinite(auth.expires_in)) {
      throw new Error("Invalid Twitch token response");
    }
    token = auth.access_token;
    expiresAt = now + (auth.expires_in - 300) * 1000;
  }

  async function helix(endpoint: "users" | "streams", params: URLSearchParams, now: number) {
    if (!token || now >= expiresAt) await refreshToken(now);
    const res = await fetch(`https://api.twitch.tv/helix/${endpoint}?${params}`, {
      headers: { Authorization: `Bearer ${token}`, "Client-Id": clientId },
      signal: AbortSignal.timeout(TWITCH_REQUEST_TIMEOUT_MS),
    });
    if (res.status === 401) token = "";
    if (!res.ok) throw new Error(`Twitch ${endpoint} HTTP ${res.status}`);
    const { data } = await res.json() as { data: Record<string, string>[] };
    if (!Array.isArray(data)) throw new Error(`Invalid Twitch ${endpoint} response`);
    const logins = new Map<string, string>();
    const [idField, loginField] = endpoint === "users" ? ["id", "login"] : ["user_id", "user_login"];
    for (const row of data) {
      const id = row[idField];
      const login = row[loginField]?.toLowerCase();
      const requested = endpoint === "users"
        ? params.has("id", id) || params.has("login", login)
        : params.has("user_id", id) && row.type === "live";
      if (!requested || typeof id !== "string" || !id || !login || !/^[a-z0-9_]+$/.test(login)) {
        throw new Error(`Invalid Twitch ${endpoint} entry`);
      }
      logins.set(id, login);
    }
    return logins;
  }

  async function checkAccounts(channels: StreamChannelPollCandidate[], now: number, eligible: StreamChannelPollCandidate[]) {
    const registered = new Set(eligible.map((channel) => channel.id));
    for (const id of nextCheck.keys()) {
      if (!registered.has(id)) nextCheck.delete(id);
    }

    const live = new Map<number, boolean>();
    const missing = new Set<string>();
    const changes = new Map<number, TwitchAccount>();
    const due = channels.filter((channel) => {
      if (channel.twitch_missing_since !== null) {
        live.set(channel.id, false);
        return now - channel.twitch_missing_since >= ACCOUNT_CHECK_MS;
      }
      return !channel.twitch_user_id || now >= (nextCheck.get(channel.id) ?? 0);
    });

    if (due.length) {
      const params = new URLSearchParams();
      for (const { twitch_user_id, channel_id } of due) {
        if (twitch_user_id) params.append("id", twitch_user_id);
        else params.append("login", channel_id.toLowerCase());
      }
      try {
        const users = await helix("users", params, now);
        const ids = new Map([...users].map(([id, login]) => [login, id]));
        for (const channel of due) {
          const { id, channel_id, twitch_user_id, twitch_missing_since } = channel;
          const login = channel_id.toLowerCase();
          const userId = twitch_user_id ?? ids.get(login);
          const current = userId && users.get(userId);
          if (!current || current !== login) {
            // A rename is definitive. A suspended/deleted account needs two
            // successful lookups at least a day apart before removal.
            if (current || twitch_missing_since !== null) missing.add(channel_id);
            else changes.set(id, { twitch_user_id, twitch_missing_since: now });
            live.set(id, false);
          } else {
            if (!twitch_user_id || twitch_missing_since !== null) {
              changes.set(id, { twitch_user_id: userId, twitch_missing_since: null });
            }
            nextCheck.set(id, now + ACCOUNT_CHECK_MS);
            live.delete(id);
          }
        }
      } catch (error) {
        logger.warn(`Twitch account lookup failed (${error})`);
      }
    }

    return { live, missing, changes };
  }

  return async (channels: StreamChannelPollCandidate[], now: number, eligible = channels) => {
    const { live, missing, changes } = await checkAccounts(channels, now, eligible);
    const streams = new URLSearchParams();
    const targets = new Map<StreamChannelPollCandidate, string>();
    for (const channel of channels) {
      if (live.has(channel.id)) continue;
      const userId = changes.get(channel.id)?.twitch_user_id ?? channel.twitch_user_id;
      if (!userId) continue;
      streams.append("user_id", userId);
      targets.set(channel, userId);
    }

    if (targets.size) {
      try {
        const active = await helix("streams", streams, now);
        for (const [channel, userId] of targets) {
          const current = active.get(userId);
          const login = channel.channel_id.toLowerCase();
          if (current && current !== login) missing.add(channel.channel_id);
          live.set(channel.id, current === login);
        }
      } catch (error) {
        logger.warn(`Twitch stream lookup failed (${error})`);
      }
    }
    return { live, missing, changes };
  };
}
