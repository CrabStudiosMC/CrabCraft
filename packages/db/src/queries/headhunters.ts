import { and, desc, eq, isNotNull, lt, lte, sql } from "drizzle-orm";
import type { Season } from "@crabcraft/shared/types";
import { db, type Database } from "../client";
import { headHuntersScores as scores, players, seasons } from "../schema";

const eligible = and(
  isNotNull(players.minecraft_uuid),
  isNotNull(players.minecraft_username),
  eq(players.is_discord_member, true),
  eq(players.awards_excluded, false),
);

export interface HeadHunter {
  uuid: string;
  username: string;
  nickname: string | null;
  hunter: number;
  bounty: number;
  entered: boolean;
}

export async function getHeadHunterMonths(season: Season, editing: boolean) {
  const now = new Date();
  const current = now.toISOString().slice(0, 7);
  now.setUTCMonth(now.getUTCMonth() + 1, 1);
  const next = now.toISOString().slice(0, 7);
  const start = season.start_date?.slice(0, 7);
  const end = season.end_date?.slice(0, 7);

  // Count explicit entries only. Carried bounties must not fill gaps in the history.
  const past = await db.selectDistinct({ month: scores.month })
    .from(scores)
    .innerJoin(players, eq(players.minecraft_uuid, scores.minecraft_uuid))
    .where(and(eligible, eq(scores.season, season.id), lt(scores.month, current)))
    .orderBy(scores.month);
  const candidates = [...past.map((row) => row.month), current];
  if (editing) candidates.push(next);
  const months = candidates.filter((month) =>
    /^(?!0000)\d{4}-(0[1-9]|1[0-2])$/.test(month)
    && (!start || month >= start) && (!end || month <= end),
  );
  return { months, defaultMonth: months.includes(current) ? current : months.at(-1) };
}

export async function getHeadHunters(
  season: string,
  month: string,
  includeNewPlayers = false,
  database: Pick<Database, "selectDistinctOn"> = db,
): Promise<HeadHunter[]> {
  const throughMonth = and(eq(scores.season, season), lte(scores.month, month));
  // A more recent hunter score must not hide the last explicit bounty.
  const latestBounty = database
    .selectDistinctOn([scores.minecraft_uuid], { uuid: scores.minecraft_uuid, points: scores.bounty_points })
    .from(scores)
    .where(and(throughMonth, isNotNull(scores.bounty_points)))
    .orderBy(scores.minecraft_uuid, desc(scores.month))
    .as("latest_bounty");

  const rows = await database
    .selectDistinctOn([players.minecraft_uuid], {
      uuid: players.minecraft_uuid,
      username: players.minecraft_username,
      nickname: players.nickname,
      month: scores.month,
      hunter: scores.hunter_points,
      bounty: latestBounty.points,
    })
    .from(players)
    .leftJoin(scores, and(eq(players.minecraft_uuid, scores.minecraft_uuid), throughMonth))
    .leftJoin(latestBounty, eq(players.minecraft_uuid, latestBounty.uuid))
    .where(and(eligible, includeNewPlayers ? undefined : isNotNull(scores.month)))
    .orderBy(players.minecraft_uuid, desc(scores.month));

  return rows.map((row) => ({
    uuid: row.uuid!,
    username: row.username!,
    nickname: row.nickname,
    hunter: row.month === month ? row.hunter! : 0,
    bounty: row.bounty ?? 0,
    entered: row.month !== null,
  })).sort((a, b) => b.hunter - a.hunter || a.username.localeCompare(b.username));
}

export interface HeadHunterChange {
  uuid: string;
  hunter: number;
  bounty: number;
  previousHunter: number;
  previousBounty: number;
}

export async function saveHeadHunterScores(
  season: Pick<Season, "id" | "start_date" | "end_date">,
  month: string,
  changes: HeadHunterChange[],
  database: Database = db,
): Promise<boolean> {
  return database.transaction(async (tx) => {
    // Serialise edits across months because an earlier edit can change a carried bounty.
    const [current] = await tx.select().from(seasons)
      .where(and(eq(seasons.id, season.id), eq(seasons.is_current, true)))
      .for("update");
    if (!current || current.start_date !== season.start_date || current.end_date !== season.end_date) return false;

    const roster = await getHeadHunters(season.id, month, true, tx);
    const byUuid = new Map(roster.map((player) => [player.uuid, player]));
    const dirty: (typeof scores.$inferInsert)[] = [];
    for (const change of changes) {
      const player = byUuid.get(change.uuid);
      const bountyChanged = change.bounty !== change.previousBounty;
      if (!player || player.hunter !== change.previousHunter) return false;
      if (bountyChanged && player.bounty !== change.previousBounty) return false;
      if (player.entered && player.hunter === change.hunter && !bountyChanged) continue;
      dirty.push({
        season: season.id,
        minecraft_uuid: change.uuid,
        month,
        hunter_points: change.hunter,
        bounty_points: bountyChanged ? change.bounty : null,
      });
    }
    if (!dirty.length) return true;

    await tx.insert(scores).values(dirty).onConflictDoUpdate({
      target: [scores.season, scores.minecraft_uuid, scores.month],
      set: {
        hunter_points: sql`excluded.hunter_points`,
        bounty_points: sql`coalesce(excluded.bounty_points, ${scores.bounty_points})`,
      },
    });
    return true;
  });
}
