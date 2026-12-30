import { desc, eq, inArray, ne, and, or, sql } from "drizzle-orm";
import { compareSeasons, isSeasonNumber, seasonNumber } from "@crabcraft/shared/seasons";
import type { Season } from "@crabcraft/shared/types";
import { db } from "../client";
import { discordAccess, playerSeasonStats, seasonGalleryChannels as channels, seasons } from "../schema";

export class SeasonError extends Error {}

export interface AdminSeason extends Season {
  discord_role_id: string | null;
  gallery_channel_ids: string[];
}

type SeasonDetails = Omit<AdminSeason, "id" | "is_current">;

const publicFields = {
  id: seasons.id,
  name: seasons.name,
  start_date: seasons.start_date,
  end_date: seasons.end_date,
  is_current: seasons.is_current,
};
const seasonFields = { ...publicFields, discord_role_id: seasons.discord_role_id };

export async function getSeasons(): Promise<Season[]> {
  return (await db.select(publicFields).from(seasons)).sort(compareSeasons);
}

// A season prepared in advance has no snapshots to show in Wrapped.
export async function getWrappedSeasons(): Promise<Season[]> {
  const rows = await db.select(publicFields).from(seasons).where(and(
    eq(seasons.is_current, false),
    inArray(seasons.id, db.select({ id: playerSeasonStats.season }).from(playerSeasonStats)),
  ));
  return rows.sort(compareSeasons).reverse();
}

export async function getAdminSeasons(): Promise<AdminSeason[]> {
  const rows = await db.select({
    ...seasonFields,
    gallery_channel_ids: sql<string[]>`array(
      select channel_id from season_gallery_channels where season_id = ${seasons.id} order by channel_id
    )`,
  }).from(seasons);
  return rows.sort(compareSeasons);
}

export async function getCurrentSeason() {
  const rows = await db.select(seasonFields).from(seasons).where(eq(seasons.is_current, true)).limit(2);
  return rows.length === 1 ? rows[0] : null;
}

export async function getSeasonByDiscordRole(roleId: string) {
  const [season] = await db.select({ id: seasons.id, is_current: seasons.is_current })
    .from(seasons).where(eq(seasons.discord_role_id, roleId))
    .orderBy(desc(seasons.is_current)).limit(1);
  return season ?? null;
}

export async function resolveSeason(id: string): Promise<Season | null> {
  const list = await getSeasons();
  const number = seasonNumber(id);
  return list.find((season) => season.id === id)
    ?? list.find((season) => number !== null && seasonNumber(season.id) === number)
    ?? null;
}

export interface GalleryChannelConfig {
  channelId: string;
  seasonId: string;
}

export async function getGalleryChannels(): Promise<GalleryChannelConfig[]> {
  const rows = await db.select().from(channels).orderBy(channels.channel_id);
  return rows.flatMap(({ channel_id, season_id }) => {
    const number = seasonNumber(season_id);
    return number === null ? [] : [{ channelId: channel_id, seasonId: String(number) }];
  });
}

function validDate(value: string) {
  if (!/^(?!0000)\d{4}-\d{2}-\d{2}$/.test(value)) return false;
  const date = new Date(value);
  return Number.isFinite(date.getTime()) && date.toISOString().startsWith(value);
}

async function saveSeason(id: string, data: SeasonDetails, create: boolean) {
  const { start_date, end_date, discord_role_id: role, gallery_channel_ids: ids } = data;
  const number = seasonNumber(id);
  if (create && !isSeasonNumber(id)) throw new SeasonError("Enter a positive season number.");
  if (!data.name.trim()) throw new SeasonError("Enter a season name.");
  if ((start_date && !validDate(start_date)) || (end_date && !validDate(end_date))) {
    throw new SeasonError("Enter a valid date.");
  }
  if (start_date && end_date && end_date < start_date) throw new SeasonError("The end date must be on or after the start date.");
  if (number === null && ids.length) throw new SeasonError("Only numbered seasons can have gallery channels.");
  if (new Set(ids).size !== ids.length || ids.some((value) => !/^\d{17,20}$/.test(value))) {
    throw new SeasonError("Choose each gallery channel once.");
  }
  if (role !== null && (!/^\d{17,20}$/.test(role) || role === process.env.DISCORD_GUILD_ID?.trim()
    || role === process.env.DISCORD_ADMIN_ROLE_ID?.trim())) {
    throw new SeasonError("Choose a player role for this season.");
  }

  await db.transaction(async (tx) => {
    await tx.execute(sql`LOCK TABLE seasons IN SHARE ROW EXCLUSIVE MODE`);
    const existing = await tx.select({ id: seasons.id }).from(seasons);
    if (create && existing.some((row) => seasonNumber(row.id) === number)) {
      throw new SeasonError("That season number is already in use.");
    }
    if (!create && !existing.some((row) => row.id === id)) throw new SeasonError("Season not found.");
    if (role) {
      const [staff] = await tx.select().from(discordAccess).where(or(
        eq(discordAccess.admin_role_id, role),
        eq(discordAccess.moderator_role_id, role),
        eq(discordAccess.game_master_role_id, role),
      )).limit(1);
      if (staff) throw new SeasonError("A staff role cannot be granted to players.");
    }
    const [linked] = await tx.select().from(channels)
      .where(and(ne(channels.season_id, id), inArray(channels.channel_id, ids))).limit(1);
    if (linked) throw new SeasonError("A gallery channel is already linked to another season.");

    const values = { name: data.name.trim(), start_date, end_date, discord_role_id: role };
    if (create) await tx.insert(seasons).values({ id, ...values });
    else await tx.update(seasons).set(values).where(eq(seasons.id, id));
    await tx.delete(channels).where(eq(channels.season_id, id));
    if (ids.length) await tx.insert(channels).values(ids.map((channel_id) => ({ channel_id, season_id: id })));
  });
}

export function createSeason({ id, ...data }: SeasonDetails & { id: string }) {
  return saveSeason(id, data, true);
}

export function updateSeason(id: string, data: SeasonDetails) {
  return saveSeason(id, data, false);
}

export async function setCurrentSeason(id: string) {
  await db.transaction(async (tx) => {
    // Readers see the previous selection until both writes commit, even during concurrent switches.
    await tx.execute(sql`LOCK TABLE seasons IN SHARE ROW EXCLUSIVE MODE`);
    const [target] = await tx.select().from(seasons).where(eq(seasons.id, id));
    if (!target) throw new SeasonError("Season not found.");
    if (target.is_current) return;
    await tx.update(seasons).set({ is_current: false }).where(eq(seasons.is_current, true));
    await tx.update(seasons).set({
      is_current: true,
      activated_at: sql`floor(extract(epoch from clock_timestamp()) * 1000)::bigint`,
    }).where(eq(seasons.id, id));
  });
}
