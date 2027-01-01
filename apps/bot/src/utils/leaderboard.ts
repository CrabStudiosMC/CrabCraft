import {
  ContainerBuilder,
  ButtonBuilder,
  ButtonStyle,
  ActionRowBuilder,
  escapeMarkdown,
  MessageFlags,
  type ChatInputCommandInteraction,
  type Client,
  type NewsChannel,
  type TextChannel,
} from "discord.js";
import { resolveSeason } from "@crabcraft/db/queries/seasons";
import logger from "./logger.js";
import { CRABCRAFT_API_URL } from "./api.js";
import { primaryContainer, componentError, componentMessage } from "./embeds.js";
import { saveLeaderboardState } from "./leaderboardState.js";
import { syncLeaderboardEmojis } from "./playerEmoji.js";
import rankEmojis from "../data/rankEmojis.json" with { type: "json" };

export interface PlayerStats {
  uuid: string;
  name: string;
  total: number;
  gold: number;
  silver: number;
  bronze: number;
}

interface CrownEntry extends Pick<PlayerStats, "uuid" | "gold" | "silver" | "bronze"> {
  username: string | null;
  nickname: string | null;
  crown_score: number;
}

export interface LeaderboardData {
  topPlayers: PlayerStats[];
  totalPoints: number;
  averagePoints: number;
  playerCount: number;
}

async function fetchLeaderboardData(
  season?: number | null,
): Promise<LeaderboardData | null> {
  try {
    // Omitting the season lets Velocity resolve the current season on every refresh.
    const url = new URL(`${CRABCRAFT_API_URL}/awards/crowns`);
    url.searchParams.set("limit", "100");
    if (season != null) {
      const pinned = await resolveSeason(String(season));
      if (!pinned) throw new Error(`Unknown season ${season}`);
      url.searchParams.set("season", pinned.id);
    }
    const response = await fetch(url);
    if (!response.ok) {
      throw new Error(`Failed to fetch leaderboard: ${response.statusText}`);
    }

    const data: { leaderboard: CrownEntry[]; total: number } = await response.json();
    const entries = data.leaderboard;

    if (!Array.isArray(entries)) {
      throw new Error("Invalid data format: 'leaderboard' is not an array");
    }

    const topPlayers: PlayerStats[] = entries.slice(0, 10).map((entry) => ({
      uuid: entry.uuid,
      name: (typeof entry.nickname === "string" && entry.nickname.trim()) ||
        entry.username || "Unknown",
      total: entry.crown_score,
      gold: entry.gold,
      silver: entry.silver,
      bronze: entry.bronze,
    }));

    const totalPoints = entries.reduce((sum, entry) => sum + entry.crown_score, 0);
    const playerCount = data.total || entries.length;
    const averagePoints = playerCount > 0 ? totalPoints / playerCount : 0;

    return {
      topPlayers,
      totalPoints,
      averagePoints,
      playerCount,
    };
  } catch (error) {
    logger.error("Error fetching leaderboard data:", error);
    return null;
  }
}

export async function fetchLeaderboardComponents(
  client: Client,
  season?: number | null,
) {
  const data = await fetchLeaderboardData(season);
  if (!data) return null;
  const emojis = await syncLeaderboardEmojis(client, data.topPlayers);

  const headerContainer = new ContainerBuilder().addTextDisplayComponents(
    (td) => td.setContent("# 🏆 CrabCraft Hall of Fame"),
    (td) => td.setContent("-# Top 10 players based on total awards earned"),
  );

  const rankingsText =
    data.topPlayers
      .map((p, i) => {
        const rankNum = `${i + 1}`;
        const rankId = (rankEmojis as Record<string, string>)[rankNum];
        const rankStr = rankId ? `<:rank_${rankNum}:${rankId}>` : `**${rankNum}.**`;
        const head = emojis.get(p.uuid);
        const headStr = head ? ` ${head}` : "";
        const name = escapeMarkdown(p.name, { maskedLink: true }).replace(/@/g, "@\u200b");
        return `${rankStr}${headStr} **${name}** - ${p.total.toLocaleString()} points (<:1st:1397647414982086829> ${p.gold}, <:2nd:1397647416681042011> ${p.silver}, <:3rd:1397647418492850226> ${p.bronze})`;
      })
      .join("\n") ||
    "No player data yet. Rankings will appear here once people are playing.";

  const rankingsContainer = new ContainerBuilder().addTextDisplayComponents(
    (td) => td.setContent("## 🎖️ Rankings"),
    (td) => td.setContent(rankingsText),
  );

  const statsText =
    data.topPlayers.length > 0
      ? `## 📊 Server Statistics\n**Total Points:** ${data.totalPoints.toLocaleString()}\n**Average:** ${Math.floor(data.averagePoints).toLocaleString()}\n-# Updates every 5 minutes`
      : "## 📊 Server Statistics\nNothing to count yet.\n-# Updates every 5 minutes";

  const viewStatsButton = new ButtonBuilder()
    .setLabel("View Full Stats")
    .setStyle(ButtonStyle.Link)
    .setURL(`https://www.crabcraft.net/leaderboard${season == null ? "" : `?season=${season}`}`);

  const statsContainer = new ContainerBuilder().addTextDisplayComponents((td) =>
    td.setContent(statsText),
  );

  const viewStatsRow = new ActionRowBuilder<ButtonBuilder>().addComponents(
    viewStatsButton,
  );

  return [headerContainer, rankingsContainer, statsContainer, viewStatsRow];
}

/** Both /admin send and /leaderboard create register a single auto-updating message. */
export async function postLeaderboard(
  interaction: ChatInputCommandInteraction,
  channel: TextChannel | NewsChannel,
) {
  await interaction.deferReply({ flags: MessageFlags.Ephemeral });
  const season = interaction.options.getInteger("season");
  const components = await fetchLeaderboardComponents(interaction.client, season);
  if (!components) {
    await interaction.editReply(componentError("Failed to fetch leaderboard data."));
    return;
  }

  try {
    const message = await channel.send({ components, flags: MessageFlags.IsComponentsV2 });
    await saveLeaderboardState({ channelId: channel.id, messageId: message.id, season });
    const target = season == null ? "the current season" : `Season ${season}`;
    await interaction.editReply(componentMessage(
      primaryContainer(`Leaderboard posted in <#${channel.id}> for ${target}. It updates every 5 minutes.`),
    ));
  } catch {
    await interaction.editReply(componentError("Failed to send the leaderboard message. Check bot permissions."));
  }
}
