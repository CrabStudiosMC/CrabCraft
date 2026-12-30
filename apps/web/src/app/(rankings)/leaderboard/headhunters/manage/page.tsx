import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { canManageHeadHunters, getHeadHuntersBoard } from "@/lib/headHunters";
import ScoreEditor from "./ScoreEditor";

export const metadata: Metadata = {
  title: "Edit Head Hunters points",
  robots: { index: false },
};

export default async function ManageHeadHuntersPage({ searchParams }: { searchParams: Promise<{ month?: string }> }) {
  if (!await canManageHeadHunters()) redirect("/leaderboard/headhunters");
  const { month: requestedMonth } = await searchParams;
  const { season, month, months, players } = await getHeadHuntersBoard(requestedMonth, true);
  if (requestedMonth && requestedMonth !== month) redirect("/leaderboard/headhunters/manage");

  if (!season) return <p className="text-center animate-in">No active season.</p>;
  if (!month) return <p className="text-center animate-in">No months available for this season.</p>;
  return (
    <ScoreEditor
      key={`${season.id}:${month}`}
      season={season.id}
      month={month}
      months={months}
      players={players}
    />
  );
}
