import type { Metadata } from "next";
import { redirect } from "next/navigation";
import PlayerStatsPage, { type Advancements, type Crown, type Details } from "@/components/PlayerStatsPage";
import { getDiscordPermissions } from "@/lib/discord";
import { leaderboardApiUrl } from "@/lib/leaderboardApi";
import { playerDisplayName } from "@/lib/playerName";
import {
  getAltOwner,
  getJoinedSeason,
  getUserByIdentifier,
  getPlayerProfile,
} from "@/lib/queries";

type Award = { id: string; title: string; description: string; icon: string; unit: string };
type PlayerAwards = { crown: Crown | null; scores: Record<string, { rank: number; score: number }> };

async function fetchStats<T>(path: string, revalidate = 30): Promise<T | null> {
  try {
    const response = await fetch(leaderboardApiUrl(path), { next: { revalidate } });
    return response.ok ? await response.json() : null;
  } catch {
    return null;
  }
}

function details(awards: Award[], scores: PlayerAwards["scores"]): Details {
  const awardUnits: Record<string, string> = {};
  const awardsById: NonNullable<Details["awardsById"]> = {};
  for (const { id, unit, title, description, icon } of awards) {
    awardUnits[id] = unit;
    awardsById[id] = { title, description, icon };
  }
  const stats = Object.fromEntries(Object.entries(scores).map(([id, { rank, score }]) => [id, { rank, value: score }]));
  return { stats, awardsById, localization: null, awardUnits };
}

interface Props {
  params: Promise<{ slug?: string[] }>;
}

export async function generateMetadata({ params }: Props): Promise<Metadata> {
  const { slug } = await params;
  const identifier = slug?.join("/") || "";

  const dbUser = await getUserByIdentifier(identifier).catch(() => null);
  const name = playerDisplayName(dbUser?.nickname, dbUser?.minecraft_username, identifier);
  const resolved = dbUser != null && dbUser.minecraft_username !== identifier;

  const isUuid = identifier.includes("-") || identifier.length === 32;
  const canonical =
    isUuid && resolved
      ? `https://www.crabcraft.net/stats/${identifier}`
      : undefined;

  return {
    title: name || "Player Stats",
    description: `View ${name}'s stats, rank, and awards on CrabCraft — a whitelisted Minecraft survival server.`,
    ...(canonical && { alternates: { canonical } }),
    openGraph: {
      title: `${name} - CrabCraft`,
      description: `View ${name}'s stats and awards on CrabCraft.`,
      images:
        resolved
          ? [`https://api.crabstudios.net/v1/renders/${identifier}/avatar?size=256`]
          : undefined,
    },
  };
}

export default async function StatsPage({ params }: Props) {
  const { slug } = await params;
  const identifier = (slug?.join("/") || "").trim();

  const [user, definitions] = await Promise.all([
    getUserByIdentifier(identifier).catch(() => null),
    fetchStats<{ awards: Award[] }>("/awards", 60),
  ]);

  if (!user) {
    const owner = await getAltOwner(identifier).catch(() => null);
    if (owner) redirect(`/stats/${owner.owner_uuid}`);
    return <PlayerStatsPage found={false} nickname={identifier} />;
  }

  const { minecraft_uuid: uuid, minecraft_username, nickname, nickname_raw, discord_id } = user;
  const { staffRole } = await getDiscordPermissions(discord_id);
  const [joinedSeason, awards, profile, advancements] = await Promise.all([
    getJoinedSeason(uuid).catch(() => null),
    fetchStats<PlayerAwards>(`/players/${uuid}/awards`),
    getPlayerProfile(uuid).catch(() => null),
    fetchStats<Advancements>(`/players/${uuid}/advancements`),
  ]);

  return (
    <PlayerStatsPage
      found
      nickname={minecraft_username}
      nicknamePlain={nickname}
      nicknameRaw={nickname_raw}
      moderator={staffRole === "moderator"}
      joinedSeason={joinedSeason}
      crown={awards?.crown ?? null}
      details={details(definitions?.awards ?? [], awards?.scores ?? {})}
      profile={profile}
      advancements={advancements}
    />
  );
}
