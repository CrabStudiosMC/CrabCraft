import type { ReactNode } from "react";
import Image from "next/image";
import {
  LeaderboardPlayerAvatar, LeaderboardPlayerLink, leaderboardPlayerName, type LeaderboardIdentity,
} from "./LeaderboardPlayer";
import Rank from "./Rank";
import Squircle from "./Squircle";

const runnerUp = {
  layout: "sm:mt-8",
  textSize: "text-[100px]",
  imgH: "h-[200px]",
  avatarSize: 56,
  nameSize: "text-lg",
  scoreSize: "text-2xl",
  padding: "p-6",
};
const styles = [
  {
    layout: "order-first sm:order-none",
    textSize: "text-[120px]",
    imgH: "h-[250px]",
    avatarSize: 72,
    nameSize: "text-xl",
    scoreSize: "text-3xl",
    padding: "p-8",
    gradient: "from-[#F59E0B] to-[#FBBF24]",
  },
  { ...runnerUp, gradient: "from-[#9CA3AF] to-[#D1D5DB]" },
  { ...runnerUp, gradient: "from-[#B45309] to-[#D97706]" },
];

type PodiumEntry = {
  player: LeaderboardIdentity;
  score: ReactNode;
  detail: ReactNode;
  fireworks?: ReactNode;
};

export function Podium({ entries, advancements = false }: {
  entries: PodiumEntry[];
  advancements?: boolean;
}) {
  if (entries.length !== 3) return null;
  return (
    <div className="grid grid-cols-1 sm:grid-cols-3 gap-4 lg:gap-6 mb-10 max-w-7xl mx-auto">
      {[1, 0, 2].map(i => {
        const { player, score, detail, fireworks } = entries[i];
        const style = styles[i];
        const placement = `${style.layout} animate-in`;
        const delay = { animationDelay: `${0.1 + i * 0.05}s` };
        const card = (
          <Squircle
            key={i}
            className={`${advancements ? "" : placement} ${player.hidden ? "" : "card-hover"} overflow-hidden bg-gradient-to-br ${style.gradient}`}
            style={advancements ? undefined : delay}
          >
            <LeaderboardPlayerLink player={player} className={`block ${style.padding} relative cursor-pointer`}>
              <span className={`hidden sm:block absolute top-1/2 left-1/2 -translate-x-1/2 -translate-y-1/2 ${style.textSize} font-bold text-white/10 z-0 select-none pointer-events-none ${advancements ? "font-mc" : ""}`}>
                {i + 1}
              </span>
              {!player.hidden && player.uuid && (
                <div className="absolute bottom-0 right-0 pointer-events-none z-0 hidden sm:block opacity-30">
                  <Image src={`https://mc-api.io/render/full/${player.uuid}`} alt="" width={140} height={280} className={`${style.imgH} w-auto`} />
                </div>
              )}
              <div className="relative z-10 flex flex-col items-start text-left gap-3">
                <LeaderboardPlayerAvatar player={player} size={style.avatarSize} imgClassName="rounded-lg" className="bg-white/20 rounded-lg" />
                <div>
                  <p className={`font-bold text-white ${style.nameSize}`}>{leaderboardPlayerName(player)}</p>
                  <p className={`font-mc text-white/90 ${style.scoreSize} mt-1`}>{score}</p>
                  {detail}
                </div>
              </div>
            </LeaderboardPlayerLink>
          </Squircle>
        );
        // Fireworks must render outside the clipped card.
        return advancements
          ? <div key={i} className={`${placement} relative`} style={delay}>{fireworks}{card}</div>
          : card;
      })}
    </div>
  );
}

export function Standing({ player, index, advancements = false, children }: {
  player: LeaderboardIdentity & { rank: number };
  index: number;
  advancements?: boolean;
  children: ReactNode;
}) {
  const columns = advancements ? "grid-cols-12" : "grid-cols-10";
  const identity = advancements ? "col-span-7 sm:col-span-4 gap-2" : "col-span-5 gap-3";
  const background = index % 2 === 0 ? "bg-paper-2/80" : "bg-paper/60 dark:bg-[#2a221b]/40";
  return (
    <LeaderboardPlayerLink
      player={player}
      className={`grid ${columns} gap-2 px-6 py-3 items-center hover:bg-orange-50/60 dark:hover:bg-[#2a221b] transition-colors relative z-10 cursor-pointer ${background}`}
    >
      <div className="col-span-2 sm:col-span-1 flex items-center justify-center">
        <Rank rank={player.rank} />
      </div>
      <div className={`${identity} flex items-center min-w-0`}>
        <LeaderboardPlayerAvatar player={player} size={28} className="bg-gray-200 dark:bg-gray-700 rounded" />
        <span className="min-w-0 font-bold text-sm text-gray-700 dark:text-gray-300">
          <span className={player.hidden ? "block" : "block truncate"}>{leaderboardPlayerName(player)}</span>
        </span>
      </div>
      {children}
    </LeaderboardPlayerLink>
  );
}
