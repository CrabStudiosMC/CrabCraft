"use client";

import { useEffect, useRef, useState } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import type { HeadHunter } from "@crabcraft/db/queries/headhunters";
import HeadHuntersMonth from "@/components/HeadHuntersMonth";
import { LeaderboardPlayerAvatar, LeaderboardPlayerLink, leaderboardPlayerName } from "@/components/LeaderboardPlayer";
import {
  ArrowDown, ArrowUp, ArrowUpDown, BookOpen, Crosshair, Crown, Pencil,
  Search, Skull, Swords, X,
} from "lucide-react";
import Squircle from "@/components/Squircle";

const columns = [
  { key: "hunter", label: "Hunter points", short: "Points", icon: Swords },
  { key: "bounty", label: "Bounty points", short: "Bounty", icon: Crosshair },
  { key: "kill", label: "Kill value", short: "Value", icon: Skull },
] as const;

function ScoringGuide() {
  const dialog = useRef<HTMLDialogElement>(null);

  return (
    <>
      <button
        type="button"
        onClick={() => dialog.current?.showModal()}
        className="flex cursor-pointer items-center gap-1.5 text-xs font-bold text-orange-700 hover:underline dark:text-orange-400 sm:text-sm"
      >
        <BookOpen size={16} /> How to play
      </button>
      <dialog
        ref={dialog}
        aria-labelledby="scoring-title"
        className="themed-scrollbar m-auto max-h-[90dvh] w-[min(40rem,92vw)] overflow-y-auto overscroll-contain rounded-3xl bg-paper px-4 pb-6 text-left text-sm leading-relaxed text-foreground shadow-xl backdrop:bg-black/60 sm:px-8 sm:pb-8"
      >
        <div className="sticky top-0 flex items-center justify-between bg-paper pt-4 pb-3 sm:pt-6">
          <h2 id="scoring-title" className="text-xl font-bold">How to play</h2>
          <button type="button" aria-label="Close" onClick={() => dialog.current?.close()} className="cursor-pointer rounded-lg p-2 hover:bg-paper-2">
            <X size={20} />
          </button>
        </div>
        <p>Message <strong>@GamingSplosion</strong> on Discord to join. Start hunting once you’re on the leaderboard and your entry has been announced.</p>
        <h3 className="mt-5 mb-1 flex items-center gap-2 font-bold text-orange-600 dark:text-orange-400">
          <Swords size={18} /> Scoring a kill
        </h3>
        <p>A solo kill adds the target’s <strong>kill value</strong> to your monthly hunter points.</p>
        <table className="my-3 w-full rounded-xl bg-paper-2 text-xs tabular-nums sm:text-sm">
          <thead>
            <tr className="border-b border-line">
              <th className="p-2 sm:px-3">Target</th>
              <th className="py-2">Hunter points</th>
              <th className="p-2 text-right sm:px-3">Your bounty</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-line">
            <tr>
              <th scope="row" className="p-2 text-left font-medium sm:px-3">Hunter</th>
              <td className="py-2">Their bounty +&nbsp;1</td>
              <td className="px-2 text-right sm:px-3">+1</td>
            </tr>
            <tr>
              <th scope="row" className="p-2 text-left font-medium sm:px-3">Headleader</th>
              <td className="py-2">Their bounty +&nbsp;2</td>
              <td className="px-2 text-right sm:px-3">+2</td>
            </tr>
          </tbody>
        </table>
        <p>You’re a <strong>Headleader</strong> if you hold or share first place with a positive hunter score.</p>
        <p className="mt-2">For a team kill, subtract 2 from the kill value, then split the remaining points between the attackers.</p>
        <p className="mt-2">Your bounty carries over each month. It can only drop if another player kills you or you receive a penalty.</p>
        <h3 className="mt-5 mb-1 flex items-center gap-2 font-bold text-orange-600 dark:text-orange-400">
          <Skull size={18} /> Logging kills
        </h3>
        <p>Drop the victim’s head in the Head Hunters crab at spawn or provide a screenshot of the death message. @GamingSplosion counts verified kills daily (GMT).</p>
        <p className="mt-2">Hunt outside safe zones. Never kill AFK hunters or enter a safe zone to escape a fight.</p>
        <h3 className="mt-5 mb-1 flex items-center gap-2 font-bold text-orange-600 dark:text-orange-400">
          <Crown size={18} /> Winning
        </h3>
        <p>Finish the month with the most hunter points to earn the <strong>Headmaster</strong> Discord role and in-game badge. Hunter points then reset to zero.</p>
        <p className="mt-2">At season end, your <strong>current hunter points and bounty</strong> are added together. The highest total wins a £10 gift card of the winner’s choice or equivalent.</p>
      </dialog>
    </>
  );
}

export default function HeadHuntersLeaderboard({ month, months, season, players, canManage }: {
  month?: string;
  months: string[];
  season?: string;
  players: HeadHunter[];
  canManage: boolean;
}) {
  const router = useRouter();
  useEffect(() => {
    const refresh = () => {
      if (document.visibilityState === "visible") router.refresh();
    };
    const timer = window.setInterval(refresh, 30_000);
    document.addEventListener("visibilitychange", refresh);
    return () => {
      window.clearInterval(timer);
      document.removeEventListener("visibilitychange", refresh);
    };
  }, [router]);

  const topHunter = players[0]?.hunter ?? 0;
  const topBounty = players.reduce((max, player) => Math.max(max, player.bounty), 0);
  let rank = 0;
  const standings = players.map((player, index) => {
    if (player.hunter !== players[index - 1]?.hunter) rank = index + 1;
    const leader = topHunter > 0 && rank === 1;
    return {
      ...player, rank, leader,
      name: leaderboardPlayerName(player),
      kill: player.bounty + (leader ? 2 : 1),
    };
  });
  const highlights = [
    { leaders: standings.filter((p) => p.leader), points: topHunter, title: "Headleader", stat: "hunter", icon: Crown },
    { leaders: standings.filter((p) => topBounty > 0 && p.bounty === topBounty), points: topBounty, title: "Highest bounty", stat: "bounty", icon: Crosshair },
  ] as const;
  const [query, setQuery] = useState("");
  const [sort, setSort] = useState<(typeof columns)[number]["key"]>("hunter");
  const [descending, setDescending] = useState(true);
  const search = query.trim().toLowerCase();
  const rows = standings
    .filter(({ name, username }) => name.toLowerCase().includes(search) || username.toLowerCase().includes(search))
    .sort((a, b) => descending ? b[sort] - a[sort] : a[sort] - b[sort]);

  return (
    <div className="mx-auto max-w-6xl">
      <div className="mb-6 flex flex-col items-center gap-3 text-xs text-gray-600 dark:text-gray-400 sm:mb-8 sm:text-sm animate-in">
        {month ? <HeadHuntersMonth month={month} months={months} /> : season ?? "No active season"}
        {canManage && season && (
          <Link href={month ? `/leaderboard/headhunters/manage?month=${month}` : "/leaderboard/headhunters/manage"} className="flex items-center gap-1.5 font-bold text-orange-700 hover:underline dark:text-orange-400">
            <Pencil size={15} /> Edit points
          </Link>
        )}
      </div>

      <div className="mb-6 grid gap-3 sm:mb-8 md:grid-cols-2 md:gap-4 lg:gap-6">
        {highlights.map(({ leaders, points, title, stat, icon: Icon }, index) => (
          <Squircle
            key={stat}
            cornerRadius={28}
            className={`card-hover relative isolate overflow-hidden p-5 text-white sm:p-6 lg:p-8 animate-in ${stat === "hunter" ? "bg-amber-500" : "bg-rose-600"}`}
            style={{ animationDelay: `${100 + index * 50}ms` }}
          >
            <div
              className={`absolute inset-0 -z-10 bg-cover bg-center opacity-55 mix-blend-luminosity ${stat === "hunter" ? "bg-[url(/wrapped/6.webp)]" : "bg-[url(/wrapped/5.webp)]"}`}
            />
            <div className={`absolute inset-0 -z-10 bg-linear-to-r to-transparent ${stat === "hunter" ? "from-[#9a3504] via-[#c44800]/85" : "from-[#630d20] via-[#b12027]/90"}`} />
            <div aria-hidden className="absolute top-1/2 right-[7%] w-[26%] max-w-20 -translate-y-1/2 drop-shadow-[0_6px_0_rgba(0,0,0,0.2)] sm:max-w-28 lg:max-w-32">
              {stat === "hunter" ? (
                <>
                  <img src="/awards/icons/damage_dealt.png" alt="" className="pixelated absolute inset-0 w-full -scale-x-100 brightness-80" />
                  <img src="/awards/icons/damage_dealt.png" alt="" className="pixelated relative w-full" />
                </>
              ) : (
                <>
                  <Crosshair strokeWidth={0.6} className="absolute -inset-[8%] size-[116%] text-white/60" />
                  <img src="/awards/icons/death.png" alt="" className="pixelated w-full -scale-x-100 brightness-125" />
                </>
              )}
            </div>
            <h2 className="flex items-center gap-2 text-[10px] font-bold uppercase tracking-widest sm:text-xs lg:text-sm">
              <Icon size={18} /> {stat === "hunter" && leaders.length > 1 ? "Headleaders" : title}
            </h2>
            <div className="mt-2 w-2/3 text-lg font-bold sm:mt-5 sm:text-xl lg:text-3xl">
              {leaders.length === 1 ? (
                <LeaderboardPlayerLink player={leaders[0]} className="flex items-center gap-2 after:absolute after:inset-0 sm:gap-3">
                  <LeaderboardPlayerAvatar player={leaders[0]} size={28} imgClassName="rounded-md" />
                  <span className="truncate">{leaders[0].name}</span>
                </LeaderboardPlayerLink>
              ) : leaders.length > 1 ? (
                <span>{leaders.length} hunters tied</span>
              ) : (
                <span>{stat === "hunter" ? "No leader yet" : "No bounty yet"}</span>
              )}
            </div>
            <p className="mt-1 text-xs font-medium sm:mt-2 sm:text-sm lg:text-base">
              <strong className="text-base sm:text-xl lg:text-2xl">{points}</strong> {stat} {points === 1 ? "point" : "points"}
            </p>
          </Squircle>
        ))}
      </div>

      <div
        className="mb-4 flex flex-wrap items-center justify-between gap-3 px-1 animate-in"
        style={{ animationDelay: "0.2s" }}
      >
        <h2 className="mr-auto text-lg font-bold tracking-tight sm:text-2xl">Standings</h2>
        <ScoringGuide />
        <label className="flex w-full items-center gap-2 rounded-2xl border border-line bg-paper px-4 py-3 text-gray-500 focus-within:ring-2 focus-within:ring-orange-500 sm:ml-2 sm:w-60 lg:ml-4 lg:w-72">
          <Search size={17} />
          <input
            type="search"
            value={query}
            onChange={(event) => setQuery(event.target.value)}
            placeholder="Search hunters…"
            aria-label="Search hunters"
            className="min-w-0 flex-1 text-sm text-foreground outline-none placeholder:text-gray-500 dark:placeholder:text-gray-400"
          />
        </label>
      </div>

      <Squircle
        cornerRadius={24}
        className="overflow-hidden bg-paper-2 animate-in"
        style={{ animationDelay: "0.25s" }}
      >
        <table className="w-full table-fixed text-center text-xs tabular-nums sm:text-sm">
          <caption className="sr-only">Head Hunters standings ranked by monthly hunter points</caption>
          <thead className="border-b border-line text-[9px] font-bold text-gray-600 dark:text-gray-400 min-[390px]:text-[10px] sm:text-xs sm:uppercase">
            <tr>
              <th scope="col" className="w-8 sm:w-18 lg:w-24"><span className="sm:hidden">#</span><span className="max-sm:hidden">Rank</span></th>
              <th scope="col" className="text-left">Player</th>
              {columns.map(({ key, label, short, icon: Icon }) => {
                const active = key === sort;
                const Arrow = active ? descending ? ArrowDown : ArrowUp : ArrowUpDown;
                return (
                  <th key={key} scope="col" aria-sort={active ? descending ? "descending" : "ascending" : undefined} className="w-[17%] sm:w-[20%]">
                    <button
                      type="button"
                      aria-label={label}
                      onClick={() => {
                        setSort(key);
                        setDescending(active ? !descending : true);
                      }}
                      className={`flex min-h-13 w-full cursor-pointer flex-col items-center justify-center gap-1 hover:text-orange-600 sm:flex-row sm:gap-1.5 sm:uppercase ${active ? "text-orange-700 dark:text-orange-400" : ""}`}
                    >
                      <span className="flex items-center gap-0.5">
                        <Icon size={15} />
                        {active && <Arrow size={12} className="sm:hidden" />}
                      </span>
                      <span className="lg:hidden">{short}</span>
                      <span className="hidden lg:inline">{label}</span>
                      <Arrow size={14} className="hidden sm:block" />
                    </button>
                  </th>
                );
              })}
            </tr>
          </thead>
          <tbody>
            {rows.map((player) => (
              <tr key={player.uuid} className="relative border-b border-line/60 font-bold last:border-0 odd:bg-paper/60 transition-colors hover:bg-orange-50/60 dark:hover:bg-[#2a221b]">
                <td className="text-gray-500 dark:text-gray-400">
                  {player.leader ? (
                    <Crown role="img" aria-label="First place" className="mx-auto size-4 fill-amber-400 text-amber-600 sm:size-5" />
                  ) : player.rank}
                </td>
                <th scope="row" className="py-3.5 text-left">
                  <LeaderboardPlayerLink
                    player={player}
                    className="flex items-center gap-1.5 text-[10px] after:absolute after:inset-0 min-[390px]:text-xs sm:gap-3 sm:text-sm"
                  >
                    <LeaderboardPlayerAvatar player={player} size={28} imgClassName="rounded-md" className="max-[359px]:hidden" />
                    <span className="wrap-anywhere">{player.name}</span>
                  </LeaderboardPlayerLink>
                </th>
                <td className="text-orange-700 dark:text-orange-400">{player.hunter}</td>
                <td className="text-red-700 dark:text-red-400">{player.bounty}</td>
                <td>+{player.kill}</td>
              </tr>
            ))}
          </tbody>
        </table>
        {rows.length === 0 && (
          <p role="status" className="px-4 py-10 text-center text-sm">
            {search ? "No hunters found." : "No scores yet."}
          </p>
        )}
      </Squircle>
    </div>
  );
}
