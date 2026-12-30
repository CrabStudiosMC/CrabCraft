import { crabcraftApiBaseUrl } from "@crabcraft/shared/api";

export function leaderboardApiUrl(path: string): string {
  return crabcraftApiBaseUrl(process.env.CRABCRAFT_API_URL) + path;
}

export async function getOnlinePlayers() {
  const response = await fetch(leaderboardApiUrl("/players"), {
    signal: AbortSignal.timeout(5000),
    cache: "no-store",
  });
  if (!response.ok) throw new Error(`Players API returned ${response.status}`);
  const data: {
    count: number;
    players: { username: string; uuid: string; nickname?: string; nickname_raw?: string }[];
  } = await response.json();
  return {
    count: data.count ?? 0,
    players: (data.players ?? []).map(({ username, uuid, nickname, nickname_raw }) => ({
      name: username, uuid, nickname, nickname_raw,
    })),
  };
}
