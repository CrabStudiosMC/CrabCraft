import type { ComponentProps } from "react";
import type { getPlayerProfile } from "@/lib/queries";
import Link from "next/link";
import Squircle from "@/components/Squircle";
import PlayerDetailedStats from "@/components/PlayerDetailedStats";
import PlayerAdvancements from "@/components/PlayerAdvancements";
import { SiTwitch, SiYoutube, SiTiktok } from "react-icons/si";
import { ColoredNickname, parseMinecraftColors } from "@/lib/parseMinecraftColors";
import { playerDisplayName } from "@/lib/playerName";

export type Details = ComponentProps<typeof PlayerDetailedStats>;
export type Advancements = ComponentProps<typeof PlayerAdvancements>;
export type Crown = { rank: number; crown_score: number; gold: number; silver: number; bronze: number };
type Profile = Awaited<ReturnType<typeof getPlayerProfile>>;

type PlayerProps = { found: false; nickname: string } | {
    found: true;
    nickname: string;
    nicknamePlain: string | null;
    nicknameRaw: string | null;
    moderator: boolean;
    joinedSeason: string | null;
    crown: Crown | null;
    details: Details;
    profile: Profile;
    advancements: Advancements | null;
};

const platforms = {
    twitch: { domain: "twitch.tv", Icon: SiTwitch, color: "text-purple-400 hover:text-purple-300" },
    youtube: { domain: "youtube.com", Icon: SiYoutube, color: "text-red-400 hover:text-red-300" },
    tiktok: { domain: "tiktok.com", Icon: SiTiktok, color: "text-pink-400 hover:text-pink-300" },
};

function ChannelLinks({ channels }: Pick<NonNullable<Profile>, "channels">) {
    if (!channels.length) return null;
    return (
        <div className="flex justify-end items-center gap-3 mb-3 pr-2">
            {channels.map(({ platform, channel_id, display_name }) => {
                const { domain, Icon, color } = platforms[platform === "twitch" || platform === "youtube" ? platform : "tiktok"];
                return (
                    <a key={platform} href={`https://${domain}/${channel_id}`} target="_blank" rel="noopener noreferrer" className={`${color} transition-all hover:scale-125`} title={display_name || channel_id}>
                        <Icon className="w-7 h-7" />
                    </a>
                );
            })}
        </div>
    );
}

function RankAndSeason({ rank, season }: { rank: number; season: string | null }) {
    const ranked = rank > 0;
    if (!ranked && !season) return null;
    return (
        <p className="text-white/70 text-sm mt-2 flex flex-wrap items-center gap-x-2 gap-y-0.5">
            {ranked && <span>Rank #{rank}</span>}
            {ranked && season && <span className="text-white/30">·</span>}
            {season && <span>Season {season}</span>}
        </p>
    );
}

const medals = [
    ["gold", "Gold", "from-[#F59E0B] to-[#FBBF24]", "0.1s"],
    ["silver", "Silver", "from-[#9CA3AF] to-[#D1D5DB]", "0.15s"],
    ["bronze", "Bronze", "from-[#B45309] to-[#D97706]", "0.2s"],
] as const;

export default function PlayerStatsPage(props: PlayerProps) {
    if (!props.found) {
        return (
            <div className="min-h-screen flex flex-col items-center justify-center gap-4 pt-24 pb-16">
                <h1 className="text-3xl font-bold text-gray-800 dark:text-gray-200">Player not found</h1>
                <p className="text-gray-500 dark:text-gray-400">No data for "{props.nickname}"</p>
                <Link href="/leaderboard" className="bg-orange-500 hover:bg-orange-600 text-white font-bold py-2 px-6 rounded-2xl transition-colors">
                    Back to Leaderboard
                </Link>
            </div>
        );
    }

    const { nickname, nicknamePlain, nicknameRaw, moderator, joinedSeason, details, crown, profile, advancements } = props;
    const rank = crown?.rank ?? 0;
    const stats = <PlayerDetailedStats {...details} />;
    // Show the real username under a nickname that spells something else
    // (a recolored username needs no repeat).
    const plainNick = nicknameRaw
        ? parseMinecraftColors(nicknameRaw).map((s) => s.text).join("")
        : playerDisplayName(nicknamePlain, nickname);
    const showUsername = Boolean(
        plainNick && plainNick.toLowerCase() !== nickname.toLowerCase(),
    );

    return (
        <div className="min-h-screen pt-16 lg:pt-24 pb-16">
            <div className={`container mx-auto px-4 ${advancements ? "max-w-6xl" : "max-w-4xl"}`}>
                {/* Header card */}
                <div className="relative mt-0 lg:mt-12 animate-in">
                    <ChannelLinks channels={profile?.channels ?? []} />
                    <Squircle cornerRadius={32} className="bg-gradient-to-br from-[#F97316] to-[#FB923C] p-8 lg:p-10 relative overflow-hidden">
                        {rank > 0 && (
                            <span className="hidden sm:block absolute top-1/2 right-6 lg:right-10 -translate-y-1/2 text-[80px] lg:text-[150px] font-bold text-white/10 z-0 select-none pointer-events-none whitespace-nowrap">
                                #{rank}
                            </span>
                        )}
                        <div className="relative z-10 pl-24 lg:pl-32 flex items-center justify-between">
                            <div>
                                <h1 className="text-3xl lg:text-4xl font-bold text-white flex items-center flex-wrap">
                                    {nicknameRaw ? <ColoredNickname raw={nicknameRaw} contrastBg="#F97316" shadow /> : plainNick}
                                    {moderator && (
                                        <span className="ml-3 inline-flex items-center group relative cursor-pointer" tabIndex={0} title="Moderator">
                                            <img
                                                src="/minecraft/item/mace.png"
                                                alt=""
                                                aria-hidden="true"
                                                className="h-6 w-6 pixelated drop-shadow-[0_0_6px_rgba(96,165,250,0.55)]"
                                            />
                                            <span className="absolute -bottom-8 left-1/2 -translate-x-1/2 bg-gray-900 text-white text-xs px-2 py-1 rounded opacity-0 group-hover:opacity-100 group-focus:opacity-100 transition-opacity whitespace-nowrap pointer-events-none">Moderator</span>
                                        </span>
                                    )}
                                </h1>
                                {showUsername && (
                                    <p className="text-white/50 text-sm mt-0.5">{nickname}</p>
                                )}
                                {profile?.discord_username && (
                                    <p className="text-white/50 text-sm mt-0.5 flex items-center gap-1.5">
                                        <svg className="w-3.5 h-3.5" viewBox="0 0 24 24" fill="currentColor"><path d="M20.3 4.4A19.6 19.6 0 0 0 15.4 3c-.2.4-.5 1-.7 1.4a18.2 18.2 0 0 0-5.4 0C9.1 4 8.8 3.4 8.6 3A19.5 19.5 0 0 0 3.7 4.4 20.2 20.2 0 0 0 .2 17.2a19.7 19.7 0 0 0 6 3 14.3 14.3 0 0 0 1.2-2 12.8 12.8 0 0 1-2-.9l.5-.4a14 14 0 0 0 12.1 0l.5.4a12.8 12.8 0 0 1-2 .9 14.3 14.3 0 0 0 1.3 2 19.7 19.7 0 0 0 6-3A20.2 20.2 0 0 0 20.3 4.4zM8 14.7c-1.1 0-2-1-2-2.3s.9-2.3 2-2.3 2 1 2 2.3-.9 2.3-2 2.3zm8 0c-1.1 0-2-1-2-2.3s.9-2.3 2-2.3 2 1 2 2.3-.9 2.3-2 2.3z" /></svg>
                                        {profile.discord_username}
                                    </p>
                                )}
                                <RankAndSeason rank={rank} season={joinedSeason} />
                            </div>
                            <div className="hidden sm:block text-right shrink-0 ml-4">
                                <p className="font-mc text-white text-4xl lg:text-5xl">{crown?.crown_score ?? 0}</p>
                                <p className="text-white/50 text-sm">points</p>
                            </div>
                        </div>
                    </Squircle>
                    <img
                        src={`https://mc-api.io/render/full/${encodeURIComponent(nickname)}/java?size=256`}
                        alt={plainNick}
                        width={140}
                        height={280}
                        className="absolute bottom-0 left-3 lg:left-6 h-[147px] lg:h-[187px] w-auto z-20"
                    />
                </div>

                {/* Stats cards */}
                <div className="grid grid-cols-3 gap-4 mt-6">
                    {medals.map(([key, label, colors, animationDelay]) => (
                        <Squircle key={key} cornerRadius={32} className={`bg-gradient-to-br ${colors} p-6 text-center animate-in`} style={{ animationDelay }}>
                            <p className="text-white/70 text-xs uppercase tracking-wider">{label}</p>
                            <p className="font-mc text-white text-3xl mt-2">{crown?.[key] ?? 0}</p>
                        </Squircle>
                    ))}
                </div>

                {advancements ? (
                    <div className="grid grid-cols-1 lg:grid-cols-[13fr_7fr] gap-4 mt-6">
                        <div className="min-w-0">{stats}</div>
                        <div className="min-w-0">
                            <PlayerAdvancements advancements={advancements.advancements} total={advancements.total} completed={advancements.completed} />
                        </div>
                    </div>
                ) : stats}

                {/* Back link */}
                <div className="mt-8 text-center animate-in" style={{ animationDelay: "0.25s" }}>
                    <Link href="/leaderboard" className="text-sm text-gray-500 dark:text-gray-400 hover:text-orange-500 transition-colors">
                        Back to Leaderboard
                    </Link>
                </div>
            </div>
        </div>
    );
}
