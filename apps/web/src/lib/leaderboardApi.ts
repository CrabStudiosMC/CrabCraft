import { crabcraftApiBaseUrl } from "@crabcraft/shared/api";

export function leaderboardApiUrl(path: string): string {
  return crabcraftApiBaseUrl(process.env.CRABCRAFT_API_URL) + path;
}

type CrownEntry = {
  rank: number;
  gold: number;
  silver: number;
  bronze: number;
  crown_score: number;
} & (
  | { hidden: true; uuid: null; username: null; nickname: null }
  | { hidden: false; uuid: string; username: string | null; nickname: string | null }
);

export async function fetchCrowns(params: URLSearchParams): Promise<CrownEntry[]> {
  const url = new URL(leaderboardApiUrl("/awards/crowns"));
  url.search = params.toString();
  const response = await fetch(url, {
    signal: AbortSignal.timeout(5000),
    next: { revalidate: 30 },
  });
  if (!response.ok) return [];
  const data: { leaderboard?: unknown } = await response.json();
  return parseCrownEntries(data?.leaderboard);
}

export function parseCrownEntries(rows: unknown): CrownEntry[] {
  if (!Array.isArray(rows)) return [];

  // Velocity omits null fields. Never forward a hidden identity to a client component.
  const entries: CrownEntry[] = [];
  for (const value of rows as unknown[]) {
    if (!value || typeof value !== "object") continue;
    const { rank, gold, silver, bronze, crown_score, hidden, uuid, username, nickname } =
      value as Record<string, unknown>;
    if (typeof rank !== "number" || typeof gold !== "number" || typeof silver !== "number" ||
        typeof bronze !== "number" || typeof crown_score !== "number") continue;
    const score = { rank, gold, silver, bronze, crown_score };
    if (hidden === true) {
      entries.push({ ...score, hidden, uuid: null, username: null, nickname: null });
    } else if (hidden === false && typeof uuid === "string" && uuid) {
      entries.push({
        ...score, hidden, uuid,
        username: typeof username === "string" ? username : null,
        nickname: typeof nickname === "string" ? nickname : null,
      });
    }
  }
  return entries;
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
