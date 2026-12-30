import { getHeadHunterMonths, getHeadHunters } from "@crabcraft/db/queries/headhunters";
import { getCurrentSeason } from "@crabcraft/db/queries/web";
import { auth } from "@/lib/auth";

export async function canManageHeadHunters() {
  const session = await auth();
  const role = session?.user?.discordStaffRole;
  return role === "moderator" || role === "game_master";
}

export async function getHeadHuntersBoard(requestedMonth?: string, editing = false) {
  const season = await getCurrentSeason();
  if (!season) return { season, month: undefined, months: [], players: [] };

  const { months, defaultMonth } = await getHeadHunterMonths(season, editing);
  const month = requestedMonth && months.includes(requestedMonth) ? requestedMonth : defaultMonth;
  const players = month ? await getHeadHunters(season.id, month, editing) : [];
  return { season, month, months, players };
}
