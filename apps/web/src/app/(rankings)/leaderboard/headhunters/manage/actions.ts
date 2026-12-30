"use server";

import { revalidatePath } from "next/cache";
import { getHeadHunterMonths, saveHeadHunterScores, type HeadHunterChange } from "@crabcraft/db/queries/headhunters";
import { getCurrentSeason } from "@crabcraft/db/queries/web";
import { canManageHeadHunters } from "@/lib/headHunters";

function validPoints(value: number, max: number) {
  return Number.isInteger(value) && value >= 0 && value <= max;
}

export async function saveScores(
  season: string,
  month: string,
  changes: HeadHunterChange[],
): Promise<{ error: string | null }> {
  if (!await canManageHeadHunters()) return { error: "A Moderator or Game Master role on Discord is required." };
  if (!Array.isArray(changes) || !changes.length) return { error: "No scores to save." };

  const seen = new Set<string>();
  for (const change of changes) {
    if (typeof change?.uuid !== "string" || !change.uuid || seen.has(change.uuid)) {
      return { error: "Invalid or duplicate player." };
    }
    seen.add(change.uuid);
    if (!validPoints(change.hunter, 999) || !validPoints(change.bounty, 999)) {
      return { error: "Points must be whole numbers between 0 and 999." };
    }
    if (!validPoints(change.previousHunter, 2147483647) || !validPoints(change.previousBounty, 2147483647)) {
      return { error: "Invalid previous scores. Refresh and try again." };
    }
  }

  try {
    const current = await getCurrentSeason();
    if (!current || current.id !== season || !(await getHeadHunterMonths(current, true)).months.includes(month)) {
      return { error: "Select an available month in the current season." };
    }
    const saved = await saveHeadHunterScores(current, month, changes);
    if (!saved) return { error: "Scores or eligibility changed. Refresh before editing again." };
  } catch (error) {
    console.error("Failed to save HeadHunters scores", error);
    return { error: "Could not confirm the save. Refresh to check the scores." };
  }

  revalidatePath("/leaderboard/headhunters");
  revalidatePath("/leaderboard/headhunters/manage");
  return { error: null };
}
