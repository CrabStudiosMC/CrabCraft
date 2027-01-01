import type { Metadata } from "next";
import Link from "next/link";
import { notFound } from "next/navigation";
import { resolveSeason } from "@crabcraft/db/queries/seasons";
import Squircle from "@/components/Squircle";
import LeaderboardVisibilityToggle from "@/components/LeaderboardVisibilityToggle";
import LeaderboardNumber from "@/components/LeaderboardNumber";
import LeaderboardRows from "@/components/LeaderboardRows";
import { Podium, Standing } from "@/components/LeaderboardStandings";
import { fetchCrowns } from "@/lib/leaderboardApi";

export const metadata: Metadata = {
  title: "Leaderboard",
  description: "View all CrabCraft players ranked by award points.",
};

export default async function LeaderboardPage({ searchParams }: {
  searchParams: Promise<{ show_hidden?: string; season?: string }>;
}) {
  const params = await searchParams;
  const showHidden = params.show_hidden === "true";
  const query = new URLSearchParams();
  if (showHidden) query.set("show_hidden", "true");
  let pinnedSeason;
  if (params.season) {
    if (typeof params.season !== "string") notFound();
    pinnedSeason = await resolveSeason(params.season);
    if (!pinnedSeason) notFound();
    query.set("season", pinnedSeason.id);
  }
  const players = await fetchCrowns(query).catch(() => []);

  return (
    <>
        <div className="text-center mb-10">
          <p className="text-gray-600 dark:text-gray-400 animate-in">
            {pinnedSeason && <>{pinnedSeason.name} · </>}
            <LeaderboardNumber value={players.length} /> players ranked by award points
          </p>
          <div
            className="mt-3 flex gap-4 justify-center flex-wrap animate-in"
            style={{ animationDelay: "0.05s" }}
          >
            <Link
              href="/awards"
              className="text-sm font-bold text-orange-500 hover:text-orange-600 transition-colors"
            >
              Browse all awards &rarr;
            </Link>
          </div>
        </div>

        <Podium entries={players.slice(0, 3).map(player => ({
          player,
          score: <><LeaderboardNumber value={player.crown_score} /> pts</>,
          detail: (
            <div className="flex gap-3 mt-2 text-xs text-white/70">
              <span>{player.gold} gold</span>
              <span>{player.silver} silver</span>
              <span>{player.bronze} bronze</span>
            </div>
          ),
        }))} />

        <div
          className="flex flex-wrap items-center justify-between gap-x-4 gap-y-1 mb-2 px-1 relative z-30 max-w-6xl mx-auto"
        >
          <div className="group relative animate-in" style={{ animationDelay: "0.25s" }} tabIndex={0}>
            <span className="text-xs text-gray-400 dark:text-gray-500 cursor-pointer hover:text-orange-500 transition-colors">
              How is this calculated?
            </span>
            <div className="absolute left-0 top-full mt-2 w-72 p-3 bg-paper-2 dark:bg-[#2a221b] rounded-xl shadow-lg border border-gray-200 dark:border-[#3d3028] opacity-0 invisible group-hover:opacity-100 group-hover:visible group-focus-within:opacity-100 group-focus-within:visible transition-all duration-200 z-50">
              <p className="text-xs text-gray-600 dark:text-gray-300 leading-relaxed">
                Points are calculated by the amount of medals a player holds.
              </p>
              <p className="text-xs text-gray-600 dark:text-gray-300 leading-relaxed mt-2">
                Medals are earned by placing{" "}
                <span className="text-yellow-500 font-bold">1st</span> (gold),{" "}
                <span className="text-gray-400 font-bold">2nd</span> (silver),
                or{" "}
                <span className="text-amber-600 font-bold">3rd</span> (bronze)
                in an award category.
              </p>
              <p className="text-xs text-gray-600 dark:text-gray-300 leading-relaxed mt-2">
                A <span className="text-yellow-500 font-bold">gold</span> medal
                is worth <span className="font-bold">5</span> points, a{" "}
                <span className="text-gray-400 font-bold">silver</span> medal is
                worth <span className="font-bold">3</span> points and a{" "}
                <span className="text-amber-600 font-bold">bronze</span> medal
                is worth <span className="font-bold">1</span> point.
              </p>
              {showHidden && (
                <p className="text-xs text-gray-600 dark:text-gray-300 leading-relaxed mt-2">
                  Showing hidden players recalculates ranks, medals and points
                  for this view. Awarded medals stay unchanged.
                </p>
              )}
            </div>
          </div>
          <div className="ml-auto">
            <LeaderboardVisibilityToggle showHidden={showHidden} />
          </div>
        </div>

        <Squircle
          cornerRadius={32}
          className="bg-paper-2 shadow-sm overflow-hidden relative animate-in max-w-6xl mx-auto"
          style={{ animationDelay: "0.25s" }}
        >
          <div className="hidden sm:grid grid-cols-10 gap-2 px-6 py-3 bg-paper/80 dark:bg-paper-2/80 text-xs font-bold text-gray-500 dark:text-gray-400 uppercase tracking-wider border-b border-gray-200 dark:border-[#3d3028] relative z-10">
            <div className="col-span-1 text-center">Rank</div>
            <div className="col-span-5">Player</div>
            <div className="col-span-1 text-center">Pts</div>
            <div className="col-span-1 text-center">Gold</div>
            <div className="col-span-1 text-center">Silver</div>
            <div className="col-span-1 text-center">Bronze</div>
          </div>

          <LeaderboardRows rows={players.map((player, i) => ({
            id: player.uuid ?? `hidden-${i}`,
            content: (
            <Standing player={player} index={i}>
              <div className="col-span-3 sm:col-span-1 text-center">
                <span className="font-bold text-orange-500 text-sm">
                  {player.crown_score}
                </span>
              </div>
              <div className="hidden sm:block col-span-1 text-center text-sm text-yellow-600 font-bold">
                {player.gold}
              </div>
              <div className="hidden sm:block col-span-1 text-center text-sm text-gray-400 font-bold">
                {player.silver}
              </div>
              <div className="hidden sm:block col-span-1 text-center text-sm text-amber-700 font-bold">
                {player.bronze}
              </div>
            </Standing>
            ),
          }))} />

          {players.length === 0 && (
            <div className="px-6 py-12 text-center text-gray-500 dark:text-gray-400 relative z-10">
              <p className="text-lg font-bold">
                {pinnedSeason ? `No rankings for ${pinnedSeason.name}` : "The new season is starting soon"}
              </p>
              <p className="text-sm mt-1">
                Rankings will appear here once players start earning awards.
              </p>
            </div>
          )}
        </Squircle>
    </>
  );
}
