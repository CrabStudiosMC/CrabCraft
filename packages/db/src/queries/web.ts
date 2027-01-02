import {
  eq,
  and,
  or,
  desc,
  sql,
  ilike,
  asc,
  count,
  inArray,
  isNull,
  gt,
  lt,
} from "drizzle-orm";
import { db } from "../client";
import { compareSeasons } from "@crabcraft/shared/seasons";
import { getCurrentSeason } from "./seasons";
import {
  players,
  playerAlts,
  applications,
  seasons as seasonsTable,
  playerSeasonStats,
  playerAwardScores,
  awards,
  streamChannels,
  blockGradientShares,
  galleryPosts,
  galleryImages,
  galleryReactions,
  galleryTags,
  galleryPostTags,
} from "../schema";
import type {
  PlayerSeasonStats,
  Season,
  LeaderboardCategory,
  TopItem,
  AdminUser,
  Application,
} from "@crabcraft/shared/types";

export interface GalleryTag {
  id: string;
  filterKey: string;
  name: string;
  emojiName: string | null;
  emojiUrl: string | null;
}

/** One cross-channel filter option, keyed by a normalised Discord tag name. */
export interface GalleryFilterTag {
  key: string;
  name: string;
  emojiName: string | null;
  emojiUrl: string | null;
}

export interface GalleryPlayerFilterOption {
  username: string;
  nickname: string | null;
  avatarUrl: string;
}

// ── Block Gradient shares ─────────────────────────────────────

export async function createBlockGradientShare(
  id: string,
  version: number,
  state: Record<string, unknown>,
): Promise<void> {
  await db
    .insert(blockGradientShares)
    .values({ id, version, state })
    .onConflictDoNothing();
}

export async function getBlockGradientShare(
  id: string,
): Promise<{ version: number; state: Record<string, unknown> } | null> {
  const [share] = await db
    .select({
      version: blockGradientShares.version,
      state: blockGradientShares.state,
    })
    .from(blockGradientShares)
    .where(eq(blockGradientShares.id, id))
    .limit(1);
  return share ?? null;
}

export interface GalleryImage {
  id: string;
  url: string;
  alt: string | null;
  width: number | null;
  height: number | null;
}

export interface GalleryReaction {
  key: string;
  name: string;
  emojiUrl: string | null;
  count: number;
}

export interface GalleryPostAuthor {
  username: string;
  nickname: string | null;
  profileHref: string | null;
  avatarUrl: string;
}

export interface GalleryPost {
  id: string;
  title: string;
  content: string | null;
  season: number;
  postedAt: Date;
  updatedAt: Date;
  author: GalleryPostAuthor;
  tags: GalleryTag[];
  images: GalleryImage[];
  reactions: GalleryReaction[];
}

export interface GalleryPostLink {
  id: string;
  title: string;
}

const visibleGalleryPost = and(eq(galleryPosts.published, true), isNull(galleryPosts.deleted_at));

const galleryAuthorFields = {
  authorDiscordUsername: galleryPosts.author_discord_username,
  authorDisplayName: galleryPosts.author_display_name,
  minecraftUsername: players.minecraft_username,
  minecraftNickname: players.nickname,
  minecraftUuid: players.minecraft_uuid,
};

const galleryTagFields = {
  id: galleryTags.discord_tag_id,
  key: sql<string>`lower(btrim(${galleryTags.name}))`,
  name: galleryTags.name,
  emojiId: galleryTags.emoji_id,
  emojiName: galleryTags.emoji_name,
};

function selectGalleryPosts() {
  return db.select({
    id: galleryPosts.thread_id,
    title: galleryPosts.title,
    content: galleryPosts.content,
    season: galleryPosts.season_number,
    postedAt: galleryPosts.posted_at,
    contentUpdatedAt: galleryPosts.content_updated_at,
    ...galleryAuthorFields,
  }).from(galleryPosts).leftJoin(players, eq(players.discord_id, galleryPosts.author_discord_id));
}

type GalleryPostRow = Awaited<ReturnType<typeof selectGalleryPosts>>[number];

function galleryTagFromRow(row: {
  id: string;
  key: string;
  name: string;
  emojiId: string | null;
  emojiName: string | null;
}): GalleryTag {
  return {
    id: row.id,
    filterKey: row.key,
    name: row.name,
    // Discord supplies a name for custom emoji too, but the website only
    // renders emojiName as text for native Unicode emoji.
    emojiName: row.emojiId ? null : row.emojiName,
    emojiUrl: row.emojiId
      ? `https://cdn.discordapp.com/emojis/${row.emojiId}.webp?size=32&quality=lossless`
      : null,
  };
}

function galleryPlayer(row: Pick<GalleryPostRow, keyof typeof galleryAuthorFields>): GalleryPlayerFilterOption {
  return {
    username: row.minecraftUsername ?? row.authorDisplayName ?? row.authorDiscordUsername,
    nickname: row.minecraftNickname,
    avatarUrl: row.minecraftUuid
      ? `https://api.crabstudios.net/v1/renders/${row.minecraftUuid}/avatar?size=64`
      : "/logo.png",
  };
}

async function hydrateGalleryPosts(
  rows: GalleryPostRow[],
): Promise<GalleryPost[]> {
  if (rows.length === 0) return [];
  const postIds = rows.map((row) => row.id);
  const [imageRows, tagRows, reactionRows] = await Promise.all([
    db
      .select({
        postId: galleryImages.post_id,
        id: galleryImages.discord_attachment_id,
        url: galleryImages.public_url,
        alt: galleryImages.alt,
        width: galleryImages.width,
        height: galleryImages.height,
      })
      .from(galleryImages)
      .where(inArray(galleryImages.post_id, postIds))
      .orderBy(asc(galleryImages.position)),
    db
      .select({
        postId: galleryPostTags.post_id,
        ...galleryTagFields,
      })
      .from(galleryPostTags)
      .innerJoin(
        galleryTags,
        eq(galleryTags.discord_tag_id, galleryPostTags.tag_id),
      )
      .where(inArray(galleryPostTags.post_id, postIds))
      .orderBy(asc(galleryTags.position), asc(galleryTags.name)),
    db
      .select({
        postId: galleryReactions.post_id,
        key: galleryReactions.emoji_key,
        emojiId: galleryReactions.emoji_id,
        name: galleryReactions.emoji_name,
        animated: galleryReactions.animated,
        count: galleryReactions.count,
      })
      .from(galleryReactions)
      .where(inArray(galleryReactions.post_id, postIds))
      .orderBy(desc(galleryReactions.count), asc(galleryReactions.emoji_key)),
  ]);

  function author(row: GalleryPostRow): GalleryPostAuthor {
    const { username, nickname, avatarUrl } = galleryPlayer(row);
    const profileHref = row.minecraftUsername ? `/stats/${encodeURIComponent(row.minecraftUsername)}` : null;
    return { username, nickname, profileHref, avatarUrl };
  }

  const posts = rows.map((row): GalleryPost => ({
    id: row.id,
    title: row.title,
    content: row.content,
    season: row.season,
    postedAt: new Date(row.postedAt * 1000),
    updatedAt: new Date(row.contentUpdatedAt * 1000),
    author: author(row),
    tags: [],
    images: [],
    reactions: [],
  }));
  const byId = new Map(posts.map((post) => [post.id, post]));
  for (const { postId, ...image } of imageRows) byId.get(postId)?.images.push(image);
  for (const tag of tagRows) byId.get(tag.postId)?.tags.push(galleryTagFromRow(tag));
  for (const { postId, emojiId, animated, key, name, count } of reactionRows) {
    byId.get(postId)?.reactions.push({
      key,
      name,
      emojiUrl: emojiId
        ? `https://cdn.discordapp.com/emojis/${emojiId}.${animated ? "gif" : "webp"}?size=48&quality=lossless`
        : null,
      count,
    });
  }
  return posts;
}

/** Newest-first, published Gallery posts with optional season/tag filters. */
export async function getGalleryPosts(options: {
  season?: number;
  tag?: string;
  player?: string;
  limit: number;
  offset: number;
}): Promise<{ posts: GalleryPost[]; total: number }> {
  const limit = Math.min(100, Math.max(1, Math.floor(options.limit)));
  const offset = Math.max(0, Math.floor(options.offset));
  const conditions = [visibleGalleryPost];
  if (options.season !== undefined) {
    conditions.push(eq(galleryPosts.season_number, options.season));
  }
  if (options.tag) {
    conditions.push(sql`EXISTS (
      SELECT 1 FROM gallery_post_tags AS selected_tag
      JOIN gallery_tags AS selected_tag_definition
        ON selected_tag_definition.discord_tag_id = selected_tag.tag_id
      WHERE selected_tag.post_id = ${galleryPosts.thread_id}
        AND lower(btrim(selected_tag_definition.name)) = lower(btrim(${options.tag}))
    )`);
  }
  if (options.player) {
    const playerPattern = `%${options.player.replace(/[\\%_]/g, "\\$&")}%`;
    conditions.push(
      or(
        ilike(players.minecraft_username, playerPattern),
        ilike(players.nickname, playerPattern),
        ilike(galleryPosts.author_display_name, playerPattern),
        ilike(galleryPosts.author_discord_username, playerPattern),
      ),
    );
  }
  const where = and(...conditions);

  const [postRows, totalRows] = await Promise.all([
    selectGalleryPosts()
      .where(where)
      .orderBy(desc(galleryPosts.posted_at), desc(galleryPosts.thread_id))
      .limit(limit)
      .offset(offset),
    db
      .select({ value: count() })
      .from(galleryPosts)
      .leftJoin(players, eq(players.discord_id, galleryPosts.author_discord_id))
      .where(where),
  ]);

  return {
    posts: await hydrateGalleryPosts(postRows),
    total: Number(totalRows[0]?.value ?? 0),
  };
}

/** One representative image chosen from the visible Gallery posts. */
export async function getRandomGalleryImage(): Promise<{
  url: string;
  alt: string | null;
} | null> {
  const [image] = await db
    .select({
      url: galleryImages.public_url,
      alt: galleryImages.alt,
    })
    .from(galleryImages)
    .innerJoin(galleryPosts, eq(galleryPosts.thread_id, galleryImages.post_id))
    .where(and(eq(galleryImages.position, 0), visibleGalleryPost))
    .orderBy(sql`random()`)
    .limit(1);
  return image ?? null;
}

export async function getGalleryFilterOptions(season?: number): Promise<{
  seasons: number[];
  tags: GalleryFilterTag[];
  players: GalleryPlayerFilterOption[];
}> {
  const [seasonRows, playerRows] = await Promise.all([
    db
      .selectDistinct({ season: galleryPosts.season_number })
      .from(galleryPosts)
      .where(visibleGalleryPost)
      .orderBy(asc(galleryPosts.season_number)),
    db
      .selectDistinctOn([galleryPosts.author_discord_id], galleryAuthorFields)
      .from(galleryPosts)
      .leftJoin(players, eq(players.discord_id, galleryPosts.author_discord_id))
      .where(visibleGalleryPost)
      .orderBy(
        galleryPosts.author_discord_id,
        desc(galleryPosts.posted_at),
      ),
  ]);
  const playerOptions = playerRows
    .map(galleryPlayer)
    .sort((left, right) => (left.nickname?.trim() || left.username).localeCompare(
      right.nickname?.trim() || right.username, "en-GB", { sensitivity: "base" },
    ));
  if (!seasonRows.length) {
    return { seasons: [], tags: [], players: [] };
  }

  const tagRows = await db
    .select(galleryTagFields)
    .from(galleryTags)
    .where(
      and(
        eq(galleryTags.available, true),
        sql`EXISTS (
          SELECT 1
          FROM gallery_posts AS post
          WHERE post.channel_id = ${galleryTags.channel_id}
            ${season === undefined ? sql`` : sql`AND post.season_number = ${season}`}
            AND post.published = TRUE
            AND post.deleted_at IS NULL
        )`,
      ),
    )
    .orderBy(
      asc(galleryTags.position),
      asc(galleryTags.name),
      desc(galleryTags.discord_tag_id),
    );

  const logicalTags = new Map<string, GalleryFilterTag>();
  for (const row of tagRows) {
    const key = row.key;
    if (!key || logicalTags.has(key)) continue;
    const tag = galleryTagFromRow(row);
    logicalTags.set(key, {
      key,
      name: row.name.trim(),
      emojiName: tag.emojiName,
      emojiUrl: tag.emojiUrl,
    });
  }

  return {
    seasons: seasonRows.map((row) => row.season),
    players: playerOptions,
    tags: [...logicalTags.values()].sort((a, b) =>
      a.name.localeCompare(b.name, "en-GB", { sensitivity: "base" }),
    ),
  };
}

export async function getGalleryPost(id: string): Promise<GalleryPost | null> {
  const rows = await selectGalleryPosts()
    .where(and(eq(galleryPosts.thread_id, id), visibleGalleryPost))
    .limit(1);
  const posts = await hydrateGalleryPosts(rows);
  return posts[0] ?? null;
}

export async function getAdjacentGalleryPosts(id: string): Promise<{
  newer: GalleryPostLink | null;
  older: GalleryPostLink | null;
}> {
  const [current] = await db
    .select({ postedAt: galleryPosts.posted_at })
    .from(galleryPosts)
    .where(and(eq(galleryPosts.thread_id, id), visibleGalleryPost))
    .limit(1);
  if (!current) return { newer: null, older: null };

  // The Discord thread ID breaks ties for posts with the same timestamp.
  const { thread_id, posted_at, title } = galleryPosts;
  async function neighbour(compare: typeof gt, order: typeof asc) {
    const [row] = await db.select({ id: thread_id, title }).from(galleryPosts)
      .where(and(visibleGalleryPost, or(
        compare(posted_at, current.postedAt),
        and(eq(posted_at, current.postedAt), compare(thread_id, id)),
      )))
      .orderBy(order(posted_at), order(thread_id))
      .limit(1);
    return row ?? null;
  }

  const [newer, older] = await Promise.all([neighbour(gt, asc), neighbour(lt, desc)]);
  return { newer, older };
}

/** Bounded until Gallery sitemaps are sharded. */
export async function getGallerySitemapEntries(): Promise<
  Array<{ id: string; updatedAt: Date }>
> {
  const rows = await db
    .select({
      id: galleryPosts.thread_id,
      updatedAt: galleryPosts.content_updated_at,
    })
    .from(galleryPosts)
    .where(visibleGalleryPost)
    .orderBy(
      desc(galleryPosts.content_updated_at),
      desc(galleryPosts.thread_id),
    )
    .limit(39_000);
  return rows.map((row) => ({
    id: row.id,
    updatedAt: new Date(Number(row.updatedAt) * 1000),
  }));
}

const categories = new Set<LeaderboardCategory>([
  "play_time_seconds", "total_distance_m", "total_blocks_mined", "mob_kills", "deaths",
  "total_items_crafted", "fish_caught", "animals_bred", "jumps", "damage_dealt",
]);

function safeParseTopItem(json: unknown): TopItem | null {
  if (!json || typeof json !== "string") return null;
  try {
    return JSON.parse(json);
  } catch {
    return null;
  }
}

export interface SeasonWithPlaytime extends Season {
  play_time_seconds: number;
}

export { getCurrentSeason, getSeasons } from "./seasons";

export async function getPlayerSeasons(
  uuid: string,
): Promise<SeasonWithPlaytime[]> {
  const rows = await db
    .select({
      id: seasonsTable.id,
      name: seasonsTable.name,
      start_date: seasonsTable.start_date,
      end_date: seasonsTable.end_date,
      is_current: seasonsTable.is_current,
      play_time_seconds: playerSeasonStats.play_time_seconds,
    })
    .from(seasonsTable)
    .innerJoin(
      playerSeasonStats,
      eq(playerSeasonStats.season, seasonsTable.id),
    )
    .where(eq(playerSeasonStats.minecraft_uuid, uuid));
  return rows.sort(compareSeasons);
}

export async function getHomepageStats(): Promise<{
  seasonCount: number;
  acceptedCurrentSeasonPlayerCount: number;
}> {
  const [seasonRows, playerRows] = await Promise.all([
    db.select({ count: count() }).from(seasonsTable),
    db
      .select({ count: count(applications.discord_id) })
      .from(applications)
      .innerJoin(
        seasonsTable,
        and(
          eq(applications.season, seasonsTable.id),
          eq(seasonsTable.is_current, true),
        ),
      )
      .where(eq(applications.status, "accepted")),
  ]);

  return {
    seasonCount: seasonRows[0]?.count ?? 0,
    acceptedCurrentSeasonPlayerCount: playerRows[0]?.count ?? 0,
  };
}

export async function getPlayerStats(
  uuid: string,
  season: string,
): Promise<PlayerSeasonStats | null> {
  const rows = await db
    .select()
    .from(playerSeasonStats)
    .where(
      and(
        eq(playerSeasonStats.minecraft_uuid, uuid),
        eq(playerSeasonStats.season, season),
      ),
    );
  if (rows.length === 0) return null;
  const row = rows[0];
  return {
    ...row,
    top_block_mined: safeParseTopItem(row.top_block_mined),
    top_mob_killed: safeParseTopItem(row.top_mob_killed),
    top_item_crafted: safeParseTopItem(row.top_item_crafted),
    top_item_used: safeParseTopItem(row.top_item_used),
    top_death_cause: safeParseTopItem(row.top_death_cause),
  };
}

export async function getPlayerRank(
  uuid: string,
  season: string,
  category: LeaderboardCategory,
): Promise<number> {
  if (!categories.has(category)) throw new Error("Invalid category");
  const col = sql.identifier(category);
  const rows = await db.execute<{ rank: string | number }>(
    sql`SELECT COUNT(*) + 1 as rank FROM player_season_stats
        WHERE season = ${season} AND ${col} > (
          SELECT COALESCE(${col}, 0) FROM player_season_stats
          WHERE minecraft_uuid = ${uuid} AND season = ${season}
        )`,
  );
  return Number(rows[0]?.rank ?? 1);
}

function average(category: LeaderboardCategory) {
  return sql`COALESCE(AVG(${playerSeasonStats[category]}), 0)`.mapWith(Number);
}

const seasonAverages = {
  avg_play_time: average("play_time_seconds"),
  avg_distance: average("total_distance_m"),
  avg_blocks: average("total_blocks_mined"),
  avg_kills: average("mob_kills"),
  avg_deaths: average("deaths"),
  player_count: count(),
};

export async function getServerAverages(season: string) {
  const [row] = await db.select(seasonAverages).from(playerSeasonStats)
    .where(eq(playerSeasonStats.season, season));
  return row;
}

type WrappedStats = Pick<PlayerSeasonStats,
  "season" | "minecraft_uuid" | "play_time_seconds" | "total_blocks_mined" |
  "mob_kills" | "total_distance_m" | "deaths" | "total_items_crafted"
>;

/** All six ranks and averages in one season scan. Tied players share a rank. */
export async function getWrappedComparison(stats: WrappedStats, database = db) {
  // Compare the displayed snapshot to other players, even if the next stats scan just arrived.
  function rank(key: keyof WrappedStats & LeaderboardCategory) {
    return sql`COUNT(*) FILTER (
      WHERE ${playerSeasonStats[key]} > ${stats[key]}
        AND ${playerSeasonStats.minecraft_uuid} <> ${stats.minecraft_uuid}
    ) + 1`.mapWith(Number);
  }

  const [comparison] = await database.select({
    averages: seasonAverages,
    ranks: {
      play_time_seconds: rank("play_time_seconds"),
      total_blocks_mined: rank("total_blocks_mined"),
      mob_kills: rank("mob_kills"),
      total_distance_m: rank("total_distance_m"),
      deaths: rank("deaths"),
      total_items_crafted: rank("total_items_crafted"),
    },
  }).from(playerSeasonStats).where(eq(playerSeasonStats.season, stats.season));
  return comparison;
}

const searchFields = {
  minecraft_uuid: players.minecraft_uuid,
  minecraft_username: players.minecraft_username,
  nickname: players.nickname,
};

type LinkedPlayer = { minecraft_uuid: string; minecraft_username: string };

export async function searchUsers(query: string, limit = 10) {
  const pattern = `%${query.replace(/[%_\\]/g, (c) => '\\' + c)}%`;
  const rows = await db
    .select(searchFields)
    .from(players)
    .where(
      or(
        ilike(players.minecraft_username, pattern),
        ilike(players.nickname, pattern),
      ),
    )
    .orderBy(asc(players.minecraft_username))
    .limit(limit);
  return rows.filter((row): row is typeof row & LinkedPlayer =>
    row.minecraft_uuid !== null && row.minecraft_username !== null,
  );
}

function playerIdentifier(table: typeof players | typeof playerAlts, value: string) {
  const id = value.replace(
    /^([0-9a-f]{8})([0-9a-f]{4})([0-9a-f]{4})([0-9a-f]{4})([0-9a-f]{12})$/i,
    "$1-$2-$3-$4-$5",
  );
  return id.includes("-") || id.length === 32
    ? eq(table.minecraft_uuid, id)
    : sql`LOWER(${table.minecraft_username}) = LOWER(${id})`;
}

export async function getUserByIdentifier(identifier: string) {
  const [row] = await db.select({
    ...searchFields,
    discord_id: players.discord_id,
    nickname_raw: players.nickname_raw,
  }).from(players).where(playerIdentifier(players, identifier)).limit(1);
  if (!row?.minecraft_uuid || !row.minecraft_username) return null;
  const { minecraft_uuid, minecraft_username, discord_id, nickname, nickname_raw } = row;
  return { minecraft_uuid, minecraft_username, discord_id, nickname, nickname_raw };
}

/**
 * Resolve an alt account (by UUID or username) to its owner's primary
 * Minecraft account. Alts live in player_alts, linked to the owner via
 * discord_id; the stats page uses this to redirect /stats/<alt> to the
 * owner's profile.
 */
export async function getAltOwner(identifier: string) {
  const [row] = await db
    .select({ owner_uuid: players.minecraft_uuid, owner_username: players.minecraft_username })
    .from(playerAlts)
    .innerJoin(players, eq(players.discord_id, playerAlts.discord_id))
    .where(playerIdentifier(playerAlts, identifier))
    .limit(1);
  if (!row?.owner_uuid || !row.owner_username) return null;
  return { owner_uuid: row.owner_uuid, owner_username: row.owner_username };
}

export async function getJoinedSeason(
  minecraftUuid: string,
): Promise<string | null> {
  const rows = await db
    .select({ season: applications.season })
    .from(applications)
    .innerJoin(players, eq(players.discord_id, applications.discord_id))
    .where(
      and(
        eq(players.minecraft_uuid, minecraftUuid),
        eq(applications.status, "accepted"),
      ),
    )
    .orderBy(asc(applications.applied_at))
    .limit(1);
  return rows[0]?.season ?? null;
}

function toApplication(row: typeof applications.$inferSelect): Application {
  return {
    discord_id: row.discord_id,
    discord_username: row.discord_username,
    minecraft_username: row.minecraft_username,
    minecraft_uuid: row.minecraft_uuid ?? "",
    age: row.age,
    age_met: row.age_met,
    policy_agreed: row.policy_agreed,
    status: row.status as Application["status"],
    join_reason: row.join_reason ?? "",
    about_you: row.about_you ?? "",
    referral_source: row.referral_source ?? "",
    denial_reason: row.denial_reason,
    season: row.season ?? "",
    applied_at: row.applied_at,
    resolved_at: row.resolved_at,
    resolved_by_discord_id: row.resolved_by_discord_id,
  };
}

export async function getUserApplications(
  discordId: string,
): Promise<Application[]> {
  const rows = await db
    .select()
    .from(applications)
    .where(eq(applications.discord_id, discordId))
    .orderBy(desc(applications.applied_at));
  return rows.map(toApplication);
}

export async function getAdminUsers(): Promise<AdminUser[]> {
  const rows = await db.execute<AdminUser>(
    sql`SELECT u.discord_id, u.discord_username, u.minecraft_username, u.minecraft_uuid,
            u.role, u.last_login_at, u.created_at,
            (SELECT a.season FROM applications a
             WHERE a.discord_id = u.discord_id AND a.status = 'accepted'
             ORDER BY a.applied_at ASC LIMIT 1) as joined_season
     FROM players u ORDER BY u.last_login_at DESC NULLS LAST`,
  );
  return rows.map((row) => ({
    ...row,
    role: row.role === "unverified" ? "unverified" : "verified",
  }));
}

export async function getPlayerProfile(
  minecraftUuid: string,
): Promise<{
  discord_username: string | null;
  channels: Array<{ platform: string; channel_id: string; display_name: string | null }>;
} | null> {
  const rows = await db
    .select({
      discord_id: players.discord_id,
      discord_username: players.discord_username,
    })
    .from(players)
    .where(eq(players.minecraft_uuid, minecraftUuid));
  if (rows.length === 0) return null;

  const channels = await db
    .select({
      platform: streamChannels.platform,
      channel_id: streamChannels.channel_id,
      display_name: streamChannels.display_name,
    })
    .from(streamChannels)
    .where(eq(streamChannels.discord_user_id, rows[0].discord_id));

  return {
    discord_username: rows[0].discord_username,
    channels,
  };
}

// ── Admin queries ───────────────────────────────────────────────

export async function getOverviewStats(): Promise<{
  playerCount: number;
  applicationsByStatus: Record<string, number>;
  currentSeason: Season | null;
  recentApplications: Application[];
}> {
  const [playerRows, statusRows, currentSeason, recentApps] = await Promise.all([
    db.select({ count: count() }).from(players),
    db.select({ status: applications.status, count: count() }).from(applications).groupBy(applications.status),
    getCurrentSeason(),
    db
      .select()
      .from(applications)
      .orderBy(desc(applications.applied_at))
      .limit(10),
  ]);

  const applicationsByStatus = Object.fromEntries(statusRows.map(({ status, count }) => [status, count]));

  return {
    playerCount: Number(playerRows[0]?.count ?? 0),
    applicationsByStatus,
    currentSeason,
    recentApplications: recentApps.map(toApplication),
  };
}

export async function getAllApplications(filters?: {
  status?: string;
  season?: string;
  limit?: number;
  offset?: number;
}): Promise<Application[]> {
  const conditions = [];
  if (filters?.status) conditions.push(eq(applications.status, filters.status));
  if (filters?.season) conditions.push(eq(applications.season, filters.season));

  const rows = await db
    .select()
    .from(applications)
    .where(and(...conditions))
    .orderBy(desc(applications.applied_at))
    .limit(filters?.limit ?? 50)
    .offset(filters?.offset ?? 0);

  return rows.map(toApplication);
}

export async function setPlayerRole(
  discordId: string,
  role: "unverified" | "verified",
): Promise<void> {
  await db
    .update(players)
    .set({ role: role, updated_at: Math.floor(Date.now() / 1000) })
    .where(eq(players.discord_id, discordId));
}

// ── Award definition queries ────────────────────────────────────

function enabledAwards(id?: string) {
  return db.select({
    id: awards.id,
    title: awards.title,
    description: awards.description,
    unit: awards.unit,
    bucket: awards.bucket,
    icon: awards.icon,
    enabled: awards.enabled,
    sort_order: awards.sort_order,
  }).from(awards).where(and(eq(awards.enabled, true), id === undefined ? undefined : eq(awards.id, id)));
}

export type AwardDefinition = Awaited<ReturnType<typeof enabledAwards>>[number];

export async function getAwardDefinitions(): Promise<AwardDefinition[]> {
  return enabledAwards().orderBy(asc(awards.bucket), asc(awards.sort_order), asc(awards.title));
}

export async function getAwardDefinition(id: string): Promise<AwardDefinition | null> {
  const [award] = await enabledAwards(id).limit(1);
  return award ?? null;
}

// ── Award score queries ─────────────────────────────────────────

export interface AwardLeaderboardEntry {
  rank: number;
  minecraft_uuid: string;
  minecraft_username: string | null;
  score: number;
  medal: number; // 0 none, 1 gold, 2 silver, 3 bronze
}

export interface AwardSummaryEntry {
  award_id: string;
  best_uuid: string | null;
  best_username: string | null;
  best_score: number;
}

export interface CrownLeaderboardEntry {
  rank: number;
  minecraft_uuid: string;
  minecraft_username: string | null;
  gold: number;
  silver: number;
  bronze: number;
  crown_score: number;
}

export interface PlayerAwardHolding {
  award_id: string;
  score: number;
  medal: number;
  rank: number;
}

/**
 * Per-award leaderboard, ordered by score desc. Serves /awards/[key].
 */
export async function getAwardLeaderboard(
  awardId: string,
  season: string,
  limit = 50,
): Promise<AwardLeaderboardEntry[]> {
  const rows = await db
    .select({
      rank: sql<number>`RANK() OVER (ORDER BY ${playerAwardScores.score} DESC)::int`,
      uuid: playerAwardScores.minecraft_uuid,
      username: players.minecraft_username,
      score: playerAwardScores.score,
      medal: playerAwardScores.medal,
    })
    .from(playerAwardScores)
    .innerJoin(
      players,
      eq(players.minecraft_uuid, playerAwardScores.minecraft_uuid),
    )
    .where(
      and(
        eq(playerAwardScores.award_id, awardId),
        eq(playerAwardScores.season, season),
        gt(playerAwardScores.score, 0),
        sql`NOT EXISTS (SELECT 1 FROM ${playerAlts} WHERE ${playerAlts.minecraft_uuid} = ${playerAwardScores.minecraft_uuid})`,
        eq(players.is_discord_member, true),
        eq(players.awards_excluded, false),
        sql`${players.last_mc_login_at} >= EXTRACT(EPOCH FROM NOW())::INTEGER - 2592000`,
      ),
    )
    .orderBy(desc(playerAwardScores.score), playerAwardScores.minecraft_uuid)
    .limit(limit);

  return rows.map((row) => ({
    rank: row.rank,
    minecraft_uuid: row.uuid,
    minecraft_username: row.username,
    score: Number(row.score),
    medal: row.medal,
  }));
}

/**
 * One-row-per-award summary: the current #1 holder for each award.
 * Used by the /awards overview page.
 */
export async function getAwardsSummary(
  season: string,
): Promise<AwardSummaryEntry[]> {
  const rows = await db.execute<{ award_id: string; best_uuid: string | null; best_username: string | null; best_score: number | string }>(
    sql`
      SELECT DISTINCT ON (p.award_id)
        p.award_id,
        p.minecraft_uuid AS best_uuid,
        u.minecraft_username AS best_username,
        p.score AS best_score
      FROM player_award_scores p
      LEFT JOIN players u ON u.minecraft_uuid = p.minecraft_uuid
      WHERE p.season = ${season}
        AND p.score > 0
        AND EXISTS (
          SELECT 1 FROM players eligible_player
          WHERE eligible_player.minecraft_uuid = p.minecraft_uuid
            AND eligible_player.is_discord_member = true
            AND eligible_player.awards_excluded = false
            AND eligible_player.last_mc_login_at >=
              EXTRACT(EPOCH FROM NOW())::INTEGER - 2592000
        )
      ORDER BY p.award_id, p.score DESC
    `,
  );
  return rows.map((row) => ({ ...row, best_score: Number(row.best_score ?? 0) }));
}

function crownScores(season: string) {
  return sql`
    SELECT
      minecraft_uuid,
      COUNT(*) FILTER (WHERE medal = 1)::int AS gold,
      COUNT(*) FILTER (WHERE medal = 2)::int AS silver,
      COUNT(*) FILTER (WHERE medal = 3)::int AS bronze,
      (COUNT(*) FILTER (WHERE medal = 1) * 5
       + COUNT(*) FILTER (WHERE medal = 2) * 3
       + COUNT(*) FILTER (WHERE medal = 3))::int AS crown_score
    FROM player_award_scores
    WHERE season = ${season} AND medal BETWEEN 1 AND 3
      AND EXISTS (
        SELECT 1 FROM players eligible_player
        WHERE eligible_player.minecraft_uuid = player_award_scores.minecraft_uuid
          AND eligible_player.is_discord_member = true
          AND eligible_player.awards_excluded = false
          AND eligible_player.last_mc_login_at >=
            EXTRACT(EPOCH FROM NOW())::INTEGER - 2592000
      )
    GROUP BY minecraft_uuid
  `;
}

/**
 * Hall of Fame ranking (crown score). Serves /leaderboard.
 *
 * Aggregates medals from player_award_scores at query time. Crown
 * score weighting: gold * 5 + silver * 3 + bronze. At our scale the
 * scan is sub-millisecond; keeping this as a live query avoids the
 * write-amplification + sync problems of a rollup table.
 */
export async function getCrownLeaderboard(
  season: string,
  limit = 100,
): Promise<CrownLeaderboardEntry[]> {
  const rows = await db.execute<Omit<CrownLeaderboardEntry, "rank">>(
    sql`
      SELECT
        c.minecraft_uuid,
        u.minecraft_username,
        c.gold,
        c.silver,
        c.bronze,
        c.crown_score
      FROM (
        ${crownScores(season)}
      ) c
      LEFT JOIN players u ON u.minecraft_uuid = c.minecraft_uuid
      WHERE c.crown_score > 0
      ORDER BY c.crown_score DESC, c.gold DESC, c.silver DESC
      LIMIT ${limit}
    `,
  );
  return rows.map((row, i) => ({ rank: i + 1, ...row }));
}

/**
 * All medal-earning award entries held by one player (for their profile page).
 * Returns rows where the player is on the podium (medal > 0). Includes per-award rank.
 */
export async function getPlayerAwardHoldings(
  uuid: string,
  season: string,
): Promise<PlayerAwardHolding[]> {
  const rows = await db.execute<{ award_id: string; score: number | string; medal: number; rank: number | string }>(
    sql`
      SELECT award_id, score, medal, rank FROM (
        SELECT
          award_id,
          minecraft_uuid,
          score,
          medal,
          RANK() OVER (PARTITION BY award_id ORDER BY score DESC) AS rank
        FROM player_award_scores
        WHERE season = ${season}
          AND score > 0
          AND EXISTS (
            SELECT 1 FROM players eligible_player
            WHERE eligible_player.minecraft_uuid = player_award_scores.minecraft_uuid
              AND eligible_player.is_discord_member = true
              AND eligible_player.awards_excluded = false
              AND eligible_player.last_mc_login_at >=
                EXTRACT(EPOCH FROM NOW())::INTEGER - 2592000
          )
      ) ranked
      WHERE minecraft_uuid = ${uuid} AND medal > 0
      ORDER BY medal ASC, score DESC
    `,
  );
  return rows.map((row) => ({ ...row, score: Number(row.score), rank: Number(row.rank) }));
}

/**
 * Single crown-score row for a player (for their profile page).
 *
 * Computes the player's medals and their rank within the
 * season slice from player_award_scores in one pass.
 * Returns null when the player has no medal-earning awards.
 */
export async function getPlayerCrownScore(
  uuid: string,
  season: string,
): Promise<CrownLeaderboardEntry | null> {
  const [first] = await db.execute<Omit<CrownLeaderboardEntry, "rank"> & { rank: number | string }>(
    sql`
      WITH crown AS (
        ${crownScores(season)}
      ),
      ranked AS (
        SELECT
          minecraft_uuid, gold, silver, bronze, crown_score,
          RANK() OVER (
            ORDER BY crown_score DESC, gold DESC, silver DESC
          ) AS rank
        FROM crown
        WHERE crown_score > 0
      )
      SELECT r.*, u.minecraft_username
      FROM ranked r
      LEFT JOIN players u ON u.minecraft_uuid = r.minecraft_uuid
      WHERE r.minecraft_uuid = ${uuid}
      LIMIT 1
    `,
  );
  return first ? { ...first, rank: Number(first.rank) } : null;
}

/**
 * All award scores a player has (score > 0) for a season/server, with rank.
 * Used for the per-player detailed stats table on their profile page.
 */
export async function getPlayerAwardScores(
  uuid: string,
  season: string,
): Promise<Record<string, { rank: number; value: number }>> {
  const rows = await db.execute<{ award_id: string; score: number | string; rank: number | string }>(
    sql`
      SELECT award_id, score, rank FROM (
        SELECT
          award_id,
          minecraft_uuid,
          score,
          RANK() OVER (PARTITION BY award_id ORDER BY score DESC) AS rank
        FROM player_award_scores
        WHERE season = ${season}
          AND score > 0
          AND EXISTS (
            SELECT 1 FROM players eligible_player
            WHERE eligible_player.minecraft_uuid = player_award_scores.minecraft_uuid
              AND eligible_player.is_discord_member = true
              AND eligible_player.awards_excluded = false
              AND eligible_player.last_mc_login_at >=
                EXTRACT(EPOCH FROM NOW())::INTEGER - 2592000
          )
      ) ranked
      WHERE minecraft_uuid = ${uuid}
    `,
  );
  const out: Record<string, { rank: number; value: number }> = {};
  for (const row of rows) {
    out[row.award_id] = { rank: Number(row.rank), value: Number(row.score) };
  }
  return out;
}

// ── Settings page queries ─────────────────────────────────────

export async function getPlayerJoinInfo(discordId: string): Promise<{ created_at: number; join_rank: number } | null> {
  const rows = await db.execute<{ created_at: number; join_rank: number }>(sql`
    SELECT created_at, (
      SELECT COUNT(*) + 1 FROM players p2 WHERE p2.created_at < players.created_at
    )::integer AS join_rank
    FROM players
    WHERE discord_id = ${discordId}
    LIMIT 1
  `);
  return rows[0] ?? null;
}

export async function isUuidPrimaryAccount(minecraftUuid: string): Promise<boolean> {
  const rows = await db
    .select({ discord_id: players.discord_id })
    .from(players)
    .where(eq(players.minecraft_uuid, minecraftUuid))
    .limit(1);
  return rows.length > 0;
}

export type Platform = "youtube" | "twitch" | "tiktok";

export async function addStreamChannelForUser(
  platform: Platform,
  channelId: string,
  discordUserId: string,
  displayName?: string,
): Promise<boolean> {
  const inserted = await db
    .insert(streamChannels)
    .values({
      platform,
      channel_id: channelId,
      discord_user_id: discordUserId,
      display_name: displayName ?? null,
    })
    .onConflictDoNothing()
    .returning({ id: streamChannels.id });
  return inserted.length > 0;
}

export async function removeStreamChannelForUser(
  platform: string,
  channelId: string,
  discordUserId: string,
  database = db,
): Promise<boolean> {
  const result = await database
    .delete(streamChannels)
    .where(
      and(
        eq(streamChannels.platform, platform),
        eq(streamChannels.channel_id, channelId),
        eq(streamChannels.discord_user_id, discordUserId),
      ),
    );
  return result.count > 0;
}

export async function getStreamChannelsForUser(
  discordUserId: string,
): Promise<{ id: number; platform: string; channel_id: string; display_name: string | null }[]> {
  return db
    .select({
      id: streamChannels.id,
      platform: streamChannels.platform,
      channel_id: streamChannels.channel_id,
      display_name: streamChannels.display_name,
    })
    .from(streamChannels)
    .where(eq(streamChannels.discord_user_id, discordUserId));
}
