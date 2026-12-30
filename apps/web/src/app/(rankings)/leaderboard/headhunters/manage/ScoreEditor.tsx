"use client";

import { useState, useTransition } from "react";
import Link from "next/link";
import { ArrowLeft, Check, Crosshair, RotateCcw, Swords, Undo2 } from "lucide-react";
import type { HeadHunter } from "@crabcraft/db/queries/headhunters";
import HeadHuntersMonth from "@/components/HeadHuntersMonth";
import { LeaderboardPlayerAvatar } from "@/components/LeaderboardPlayer";
import { Button } from "@/components/ui/button";
import { saveScores } from "./actions";
import PlayerPicker from "./PlayerPicker";

const fields = [
  { name: "hunter", label: "Hunter", icon: Swords, colour: "text-orange-600 dark:text-orange-400" },
  { name: "bounty", label: "Bounty", icon: Crosshair, colour: "text-red-600 dark:text-red-400" },
] as const;

interface Draft {
  original: HeadHunter;
  hunter: string;
  bounty: string;
}

function initialDraft(player: HeadHunter): Draft {
  return { original: player, hunter: String(player.hunter), bounty: String(player.bounty) };
}

function scoresChanged({ original, hunter, bounty }: Draft) {
  return hunter !== String(original.hunter) || bounty !== String(original.bounty);
}

function Points({ label, value, autoFocus, onChange }: {
  label: string;
  value: string;
  autoFocus: boolean;
  onChange: (value: string) => void;
}) {
  const score = Number(value);
  const step = "h-9 min-w-0 flex-1 cursor-pointer rounded-lg text-xs font-bold hover:bg-orange-500/15 hover:text-orange-600 disabled:pointer-events-none disabled:opacity-30";
  return (
    <div className="mx-auto flex max-w-40 items-center rounded-xl border border-line bg-paper p-0.5">
      <button type="button" className={step} disabled={score <= 0} aria-label={`−1 ${label}`} onClick={() => onChange(String(score - 1))}>−1</button>
      <input
        type="text" inputMode="numeric" required maxLength={3} pattern="[0-9]{1,3}"
        value={value} aria-label={label} autoFocus={autoFocus}
        onFocus={(event) => event.target.select()}
        onChange={(event) => {
          if (/^\d*$/.test(event.target.value)) onChange(event.target.value);
        }}
        className="h-9 w-12 scroll-mt-56 rounded-lg bg-paper-2 text-center text-sm font-bold tabular-nums outline-orange-500 sm:w-15"
      />
      <button type="button" className={step} disabled={score >= 999} aria-label={`+1 ${label}`} onClick={() => onChange(String(score + 1))}>+1</button>
    </div>
  );
}

export default function ScoreEditor({ players, season, month, months }: {
  players: HeadHunter[];
  season: string;
  month: string;
  months: string[];
}) {
  const [drafts, setDrafts] = useState<Record<string, Draft>>({});
  const [pending, startTransition] = useTransition();
  const [result, setResult] = useState<{ error: string | null } | null>(null);
  const changes = Object.values(drafts);
  const dirty = changes.length > 0;
  const available = players.filter((player) => !player.entered && !drafts[player.uuid]);
  const rows = [
    ...changes.filter(({ original }) => !original.entered).map(({ original }) => original),
    ...players.filter((player) => player.entered),
  ];

  function edit(draft: Draft) {
    const { original } = draft;
    const next = { ...drafts };
    if (original.entered && !scoresChanged(draft)) {
      delete next[original.uuid];
    } else {
      next[original.uuid] = draft;
    }
    setDrafts(next);
    setResult(null);
  }

  function canLeave() {
    return !pending && (!dirty || window.confirm("Discard unsaved changes?"));
  }

  function save() {
    startTransition(async () => {
      const response = await saveScores(season, month, changes.map(({ original, hunter, bounty }) => ({
        uuid: original.uuid,
        hunter: Number(hunter),
        bounty: Number(bounty),
        previousHunter: original.hunter,
        previousBounty: original.bounty,
      })));
      setResult(response);
      if (!response.error) setDrafts({});
    });
  }

  return (
    <form
      className="mx-auto max-w-4xl"
      onSubmit={(event) => {
        event.preventDefault();
        if (dirty && !pending) save();
      }}
    >
      <div className="mb-6 flex flex-col items-center gap-3 text-xs text-gray-600 dark:text-gray-400 sm:mb-8 sm:text-sm animate-in">
        <HeadHuntersMonth month={month} months={months} disabled={pending} onLeave={canLeave} />
        <Link
          href={`/leaderboard/headhunters?month=${month}`}
          onNavigate={(event) => { if (!canLeave()) event.preventDefault(); }}
          className="flex items-center gap-1.5 font-bold text-orange-700 hover:underline dark:text-orange-400"
        >
          <ArrowLeft size={15} /> Back to standings
        </Link>
      </div>

      <div className="sticky top-20 z-10 mb-3 rounded-2xl bg-paper/95 py-2 backdrop-blur-sm xl:top-26 animate-in" style={{ animationDelay: "0.1s" }}>
        <div className="flex items-center justify-end gap-1 sm:gap-4">
          <h2 className="mr-auto text-2xl font-bold tracking-tight max-sm:sr-only">Edit points</h2>
          {available.length > 0 && (
            <PlayerPicker players={available} disabled={pending} onAdd={(player) => edit(initialDraft(player))} />
          )}
          {dirty && (
            <Button type="button" variant="ghost" size="icon" disabled={pending} aria-label="Discard changes" title="Discard changes" onClick={() => { setDrafts({}); setResult(null); }}>
              <Undo2 size={17} />
            </Button>
          )}
          <Button type="submit" disabled={pending || !dirty} aria-live="polite" className="gap-1.5 px-3 text-xs sm:min-w-40 sm:text-sm">
            {pending ? "Saving…" : result?.error === null ? <><Check size={16} /> Saved</> : "Save changes"}
          </Button>
        </div>
        {result?.error && <p role="alert" className="mt-2 text-sm text-red-700 dark:text-red-400">{result.error}</p>}
      </div>

      <fieldset disabled={pending} className="divide-y divide-line overflow-hidden rounded-3xl bg-paper-2 animate-in" style={{ animationDelay: "0.15s" }}>
        <div className="hidden grid-cols-[1fr_10rem_10rem] items-center gap-6 px-6 py-4 text-xs font-bold uppercase text-gray-600 dark:text-gray-400 sm:grid">
          Player
          {fields.map(({ label, icon: Icon, colour }) => (
            <span key={label} className="flex items-center justify-center gap-1.5"><Icon size={16} className={colour} /> {label}</span>
          ))}
        </div>
        {rows.map((player) => {
          const draft = drafts[player.uuid] ?? initialDraft(player);
          return (
            <div key={player.uuid} className={`grid grid-cols-2 items-center gap-3 px-3 py-4 sm:grid-cols-[minmax(0,1fr)_10rem_10rem] sm:gap-6 sm:px-6 sm:py-3 ${drafts[player.uuid] ? "bg-orange-500/10" : "even:bg-paper/55"}`}>
              <div className="col-span-full flex min-w-0 items-center gap-3 sm:col-span-1">
                <LeaderboardPlayerAvatar player={player} size={32} imgClassName="rounded-md" />
                <div className="min-w-0 text-sm">
                  <p className="truncate font-bold">{player.username}</p>
                  {player.nickname && <p className="truncate text-xs opacity-60">{player.nickname}</p>}
                </div>
                <Button
                  type="button"
                  variant="ghost"
                  size="icon"
                  className="ml-auto shrink-0 hover:bg-orange-500/10 hover:text-orange-600 dark:hover:text-orange-400"
                  aria-label={`Undo score changes for ${player.username}`}
                  title="Undo score changes"
                  disabled={!scoresChanged(draft)}
                  onClick={() => edit(initialDraft(draft.original))}
                >
                  <RotateCcw size={17} />
                </Button>
              </div>
              {fields.map(({ name, label, icon: Icon, colour }) => (
                <div key={name}>
                  <span className="mb-1.5 flex items-center justify-center gap-1.5 text-xs font-medium sm:hidden">
                    <Icon size={14} className={colour} /> {label}
                  </span>
                  <Points
                    label={`${label} points for ${player.username}`}
                    value={draft[name]}
                    autoFocus={!player.entered && name === "hunter"}
                    onChange={(value) => edit({ ...draft, [name]: value })}
                  />
                </div>
              ))}
            </div>
          );
        })}
        {rows.length === 0 && <p className="p-8 text-center text-sm">No hunters yet.</p>}
      </fieldset>
    </form>
  );
}
