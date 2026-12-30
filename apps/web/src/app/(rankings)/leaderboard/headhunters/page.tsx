import type { Metadata } from "next";
import { redirect } from "next/navigation";
import HeadHuntersLeaderboard from "@/components/HeadHuntersLeaderboard";
import { canManageHeadHunters, getHeadHuntersBoard } from "@/lib/headHunters";

export const metadata: Metadata = {
  title: "Head Hunters Leaderboard",
  description: "Monthly Head Hunters standings, bounties and kill values.",
};

export default async function HeadHuntersPage({ searchParams }: { searchParams: Promise<{ month?: string }> }) {
  const { month } = await searchParams;
  const [board, canManage] = await Promise.all([getHeadHuntersBoard(month), canManageHeadHunters()]);
  if (month && month !== board.month) redirect("/leaderboard/headhunters");
  return (
    <HeadHuntersLeaderboard
      season={board.season?.name}
      month={board.month}
      months={board.months}
      players={board.players}
      canManage={canManage}
    />
  );
}
