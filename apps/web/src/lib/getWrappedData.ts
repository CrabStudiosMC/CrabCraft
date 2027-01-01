import { redirect } from "next/navigation";
import { auth } from "@/lib/auth";
import { getPlayerStats, getWrappedComparison } from "@/lib/queries";
import type { WrappedDataResult } from "./wrappedTypes";
import { playerDisplayName } from "./playerName";

export async function getWrappedData(season: string): Promise<WrappedDataResult> {
  const session = await auth();
  if (!session?.user) redirect("/login");
  const { minecraftUuid, minecraftNickname, minecraftUsername, name } = session.user;
  if (!minecraftUuid) return { kind: "no-mc" };

  try {
    const stats = await getPlayerStats(minecraftUuid, season);
    if (!stats) return { kind: "no-data" };
    const { averages, ranks } = await getWrappedComparison(stats);
    return {
      kind: "ok",
      data: {
        stats, averages, ranks, season,
        playerName: playerDisplayName(minecraftNickname, minecraftUsername, name ?? "Player"),
        playerUuid: minecraftUuid,
        totalPlayers: averages.player_count,
      },
    };
  } catch (e) {
    console.error("Failed to load wrapped data:", e);
    return { kind: "fetch-error" };
  }
}
