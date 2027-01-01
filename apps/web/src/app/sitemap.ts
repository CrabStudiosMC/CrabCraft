import type { MetadataRoute } from "next";
import { getGallerySitemapEntries } from "@crabcraft/db/queries/web";
import { leaderboardApiUrl } from "@/lib/leaderboardApi";
import { searchUsers } from "@/lib/queries";

export const revalidate = 3600;

const BASE_URL = "https://www.crabcraft.net";
const MAX_GALLERY_SITEMAP_ENTRIES = 39_000;

export default async function sitemap(): Promise<MetadataRoute.Sitemap> {
  const staticRoutes: MetadataRoute.Sitemap = [
    { url: BASE_URL, changeFrequency: "daily", priority: 1 },
    { url: `${BASE_URL}/join`, changeFrequency: "weekly", priority: 0.9 },
    { url: `${BASE_URL}/leaderboard`, changeFrequency: "hourly", priority: 0.9 },
    { url: `${BASE_URL}/awards`, changeFrequency: "daily", priority: 0.8 },
    { url: `${BASE_URL}/gallery`, changeFrequency: "daily", priority: 0.8 },
    { url: `${BASE_URL}/games/block-hunt`, changeFrequency: "daily", priority: 0.7 },
    { url: `${BASE_URL}/games/item-hunt`, changeFrequency: "daily", priority: 0.7 },
    { url: `${BASE_URL}/games/mob-hunt`, changeFrequency: "daily", priority: 0.7 },
    { url: `${BASE_URL}/tools/rgb-nickname`, changeFrequency: "monthly", priority: 0.6 },
    { url: `${BASE_URL}/tools/block-gradient`, changeFrequency: "monthly", priority: 0.6 },
    { url: `${BASE_URL}/tools/pixel-art-generator`, changeFrequency: "monthly", priority: 0.6 },
    { url: `${BASE_URL}/tools/circle-generator`, changeFrequency: "monthly", priority: 0.6 },
    { url: `${BASE_URL}/tools/stack-calculator`, changeFrequency: "monthly", priority: 0.6 },
    { url: `${BASE_URL}/tools/beacon-calculator`, changeFrequency: "monthly", priority: 0.6 },
    { url: `${BASE_URL}/tools/xp-calculator`, changeFrequency: "monthly", priority: 0.6 },
    { url: `${BASE_URL}/tools/enchantment-planner`, changeFrequency: "monthly", priority: 0.6 },
    { url: `${BASE_URL}/tools/portal-calculator`, changeFrequency: "monthly", priority: 0.6 },
    { url: `${BASE_URL}/wrapped`, changeFrequency: "weekly", priority: 0.7 },
    { url: `${BASE_URL}/privacy`, changeFrequency: "yearly", priority: 0.3 },
    { url: `${BASE_URL}/terms`, changeFrequency: "yearly", priority: 0.3 },
  ];

  const [players, awards, gallery] = await Promise.all([
    searchUsers("", 10000).catch(() => []),
    fetchAwards().catch(() => []),
    getGallerySitemapEntries().catch(() => []),
  ]);

  return [
    ...staticRoutes,
    ...players.map(({ minecraft_uuid }) => ({
      url: `${BASE_URL}/stats/${minecraft_uuid}`,
      changeFrequency: "daily" as const,
      priority: 0.5,
    })),
    ...awards.map(({ id }) => ({
      url: `${BASE_URL}/awards/${id}`,
      changeFrequency: "daily" as const,
      priority: 0.4,
    })),
    ...gallery.slice(0, MAX_GALLERY_SITEMAP_ENTRIES).map(({ id, updatedAt }) => ({
      url: `${BASE_URL}/gallery/${id}`,
      lastModified: updatedAt,
      changeFrequency: "weekly" as const,
      priority: 0.6,
    })),
  ];
}

async function fetchAwards() {
  const res = await fetch(leaderboardApiUrl("/awards"), {
    signal: AbortSignal.timeout(10000),
    next: { revalidate: 3600 },
  });
  if (!res.ok) return [];
  const data: { awards?: { id: string }[] } = await res.json();
  return Array.isArray(data.awards) ? data.awards : [];
}
