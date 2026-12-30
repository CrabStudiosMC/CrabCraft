import { crabcraftApiBaseUrl } from "@crabcraft/shared/api";

export function leaderboardApiUrl(path: string): string {
  return crabcraftApiBaseUrl(process.env.CRABCRAFT_API_URL) + path;
}

// Next bundles pages and route handlers separately. Share one in-flight request
// per server process, with a hard expiry so stale names cannot linger on errors.
const playerCache = globalThis as typeof globalThis & {
  crabcraftOnlinePlayers?: {
    url: string;
    expiresAt: number;
    result: ReturnType<typeof fetchOnlinePlayers>;
  };
};

export async function getOnlinePlayers() {
  const url = leaderboardApiUrl("/players");
  const cached = playerCache.crabcraftOnlinePlayers;
  if (cached?.url === url && Date.now() < cached.expiresAt) return cached.result;

  const result = fetchOnlinePlayers(url);
  playerCache.crabcraftOnlinePlayers = { url, expiresAt: Date.now() + 10_000, result };
  return result;
}

async function fetchOnlinePlayers(url: string) {
  const response = await fetch(url, {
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
