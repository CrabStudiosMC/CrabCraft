import { useRef, useState } from "react";
import { ChevronDown, Search, UserPlus } from "lucide-react";
import type { HeadHunter } from "@crabcraft/db/queries/headhunters";
import { LeaderboardPlayerAvatar } from "@/components/LeaderboardPlayer";
import { Button } from "@/components/ui/button";

export default function PlayerPicker({ players, disabled, onAdd }: {
  players: HeadHunter[];
  disabled: boolean;
  onAdd: (player: HeadHunter) => void;
}) {
  const trigger = useRef<HTMLButtonElement>(null);
  const list = useRef<HTMLDivElement>(null);
  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState("");
  const [active, setActive] = useState(0);
  const search = query.trim().toLowerCase();
  const matches = search ? players.filter((player) =>
    player.username.toLowerCase().includes(search) || player.nickname?.toLowerCase().includes(search)
  ) : players;

  function choose(player: HeadHunter) {
    setOpen(false);
    onAdd(player);
  }

  return (
    <div
      className="relative max-sm:mr-auto"
      onBlur={(event) => {
        if (!event.currentTarget.contains(event.relatedTarget)) setOpen(false);
      }}
    >
      <Button
        ref={trigger}
        type="button"
        variant="ghost"
        className="gap-1.5 px-1 text-xs font-bold text-orange-700 hover:bg-orange-500/10 dark:text-orange-400 sm:px-3 sm:text-sm"
        disabled={disabled}
        aria-expanded={open}
        aria-haspopup="listbox"
        onClick={() => {
          setQuery("");
          setActive(0);
          setOpen(!open);
        }}
      >
        <UserPlus size={16} className="max-[380px]:hidden" /> Add player
        <ChevronDown size={14} className={open ? "rotate-180" : ""} />
      </Button>
      {open && (
        <div className="absolute top-full left-0 mt-1 w-[min(21rem,calc(100vw-3rem))] rounded-2xl border border-line bg-paper p-2 shadow-xl sm:right-0 sm:left-auto">
          <label className="mb-1.5 flex items-center gap-2 rounded-xl bg-paper-2 px-3 text-gray-500 focus-within:ring-2 focus-within:ring-orange-500">
            <Search size={16} />
            <input
              type="search" role="combobox" autoFocus autoComplete="off"
              aria-label="Search players" placeholder="Search players…"
              aria-expanded="true" aria-autocomplete="list" aria-controls="available-hunters"
              aria-activedescendant={matches[active] ? `hunter-option-${active}` : undefined}
              className="h-10 min-w-0 flex-1 text-sm text-foreground outline-none"
              value={query}
              onChange={(event) => {
                setQuery(event.target.value);
                setActive(0);
                list.current?.scrollTo(0, 0);
              }}
              onKeyDown={(event) => {
                if (event.key === "Enter") {
                  event.preventDefault();
                  if (matches[active]) choose(matches[active]);
                } else if (event.key === "Escape") {
                  event.preventDefault();
                  setOpen(false);
                  trigger.current?.focus();
                } else if (event.key === "ArrowDown" || event.key === "ArrowUp") {
                  event.preventDefault();
                  const next = active + (event.key === "ArrowDown" ? 1 : -1);
                  if (!matches[next]) return;
                  setActive(next);
                  list.current?.children[next]?.scrollIntoView({ block: "nearest" });
                }
              }}
            />
          </label>
          <div ref={list} id="available-hunters" role="listbox" aria-label="Available players" className="themed-scrollbar max-h-[min(17rem,40dvh)] overflow-y-auto overscroll-contain">
            {matches.map((player, index) => (
              <button
                key={player.uuid} id={`hunter-option-${index}`} type="button" tabIndex={-1}
                role="option" aria-selected={index === active}
                className="flex w-full cursor-pointer items-center gap-3 rounded-xl px-3 py-2 text-left text-sm aria-selected:bg-orange-500/15"
                onMouseDown={(event) => event.preventDefault()}
                onMouseMove={() => setActive(index)}
                onClick={() => choose(player)}
              >
                <span aria-hidden><LeaderboardPlayerAvatar player={player} size={28} loading="lazy" /></span>
                <span className="min-w-0">
                  <span className="block truncate font-bold">{player.username}</span>
                  {player.nickname && <span className="block truncate text-xs opacity-60">{player.nickname}</span>}
                </span>
              </button>
            ))}
          </div>
          {!matches.length && <p role="status" className="py-4 text-center text-sm">No players found.</p>}
        </div>
      )}
    </div>
  );
}
