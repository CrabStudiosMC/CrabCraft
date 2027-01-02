import { fetchWithTimeout } from "./http.js";
import {
  ActionRowBuilder,
  AttachmentBuilder,
  StringSelectMenuBuilder,
  StringSelectMenuOptionBuilder,
} from "discord.js";
import { generatePlayerCard, type PlayerCardStats } from "./playerCard.js";
import logger from "./logger.js";
import { CRABCRAFT_API_URL as API } from "./api.js";

/** customId prefix for the season-switch dropdown: `playerinfo:season:<uuid>`. */
export const SEASON_SELECT_PREFIX = "playerinfo:season:";

export interface ResolvedTarget {
  uuid: string;
  username: string | null;
  nickname?: string | null;
  discordUsername: string | null;
}

export interface Season {
  id: string;
  name: string;
}

interface CrownResponse {
  crown?: { rank: number; gold: number; silver: number; bronze: number; crown_score: number } | null;
  username?: string | null;
}
interface StatsResponse {
  username?: string | null;
  stats?: PlayerCardStats | null;
}
interface SeasonsResponse {
  seasons?: Season[];
}

type FetchResult<T> =
  | { status: "ok"; data: T }
  | { status: "http-error" | "unreachable"; data: null };

async function fetchJson<T>(url: string): Promise<FetchResult<T>> {
  try {
    const res = await fetchWithTimeout(url, {}, 5000);
    if (!res.ok) return { status: "http-error", data: null };
    return { status: "ok", data: await res.json() };
  } catch (err) {
    logger.warn(`playerinfo: fetch failed for ${url}: ${(err as Error).message}`);
    return { status: "unreachable", data: null };
  }
}

/** Seasons the player has stat data for, newest first. Empty on error/none. */
export async function fetchPlayerSeasons(uuid: string): Promise<Season[]> {
  const res = await fetchJson<SeasonsResponse>(`${API}/players/${uuid}/seasons`);
  return res.data?.seasons ?? [];
}

export type ViewReply = {
  components: ActionRowBuilder<StringSelectMenuBuilder>[];
  files: AttachmentBuilder[];
};

/**
 * Build the /playerinfo message for a given season: fetches that season's stats
 * + crown, renders the card, and appends a season-switch dropdown when the
 * player has data in more than one season. Returns `{ error }` only when the API
 * is unreachable (a 404 for a season is a valid empty-card state).
 */
export async function buildPlayerInfoReply(
  target: ResolvedTarget,
  seasonId: string,
  seasonName: string | null,
  seasons: Season[],
): Promise<ViewReply | { error: string }> {
  const seasonQuery = seasonId ? `?season=${encodeURIComponent(seasonId)}` : "";
  const [stats, awards] = await Promise.all([
    fetchJson<StatsResponse>(`${API}/players/${target.uuid}/stats${seasonQuery}`),
    fetchJson<CrownResponse>(`${API}/players/${target.uuid}/awards${seasonQuery}`),
  ]);

  if (stats.status === "unreachable" && awards.status === "unreachable") {
    return { error: "Could not reach the CrabCraft API. Try again in a bit." };
  }

  const { rank, crown_score, gold, silver, bronze } = awards.data?.crown ?? {};
  const displayName =
    target.nickname?.trim() || target.username || stats.data?.username || awards.data?.username || target.uuid.slice(0, 8);

  const buffer = await generatePlayerCard({
    uuid: target.uuid,
    username: displayName,
    discordUsername: target.discordUsername,
    rank: rank ?? 0, points: crown_score ?? 0, gold: gold ?? 0, silver: silver ?? 0, bronze: bronze ?? 0,
    season: seasonName,
    stats: stats.data?.stats ?? null,
  });

  const file = new AttachmentBuilder(buffer, { name: "playerinfo.png" });
  const components: ViewReply["components"] = [];

  // Only worth a dropdown when there's more than one season to switch between.
  if (seasons.length > 1) {
    const menu = new StringSelectMenuBuilder()
      .setCustomId(`${SEASON_SELECT_PREFIX}${target.uuid}`)
      .setPlaceholder(seasonName ?? "Select a season")
      .addOptions(
        seasons.slice(0, 25).map((s) =>
          new StringSelectMenuOptionBuilder()
            .setLabel(s.name)
            .setValue(s.id)
            .setDefault(s.id === seasonId),
        ),
      );
    components.push(new ActionRowBuilder<StringSelectMenuBuilder>().addComponents(menu));
  }

  return { components, files: [file] };
}

/**
 * Choose which season to show first: the current season when the player has data
 * for it, otherwise their most recent season with data, otherwise the current
 * season id (the card then renders empty).
 */
export function pickInitialSeason(
  seasons: Season[],
  current: Season | null,
): { id: string; name: string | null } {
  const selected = current && seasons.some(s => s.id === current.id) ? current : seasons[0] ?? current;
  return { id: selected?.id ?? "", name: selected?.name ?? null };
}
