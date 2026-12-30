"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { BarChart3, ChevronDown } from "lucide-react";
import { Fragment, useRef, useState } from "react";

const leaderboards = [
  { href: "/leaderboard", label: "Awards" },
  { href: "/leaderboard/advancements", label: "Advancements" },
  { href: "/leaderboard/headhunters", label: "Head Hunters" },
];

function isCurrentBoard(pathname: string, href: string) {
  return pathname === href || (href !== "/leaderboard" && pathname.startsWith(`${href}/`));
}

export function LeaderboardMenu({ label, onMobileNavigate }: { label: string; onMobileNavigate?: () => void }) {
  const pathname = usePathname();
  const [open, setOpen] = useState<"hover" | "expanded" | null>(null);
  const toggle = useRef<HTMLButtonElement>(null);
  const active = pathname.startsWith("/leaderboard");

  function navigate() {
    setOpen(null);
    onMobileNavigate?.();
  }

  return (
    <div
      className="relative"
      onPointerEnter={(event) => {
        if (!onMobileNavigate && event.pointerType === "mouse" && !open) setOpen("hover");
      }}
      onPointerLeave={(event) => {
        if (!onMobileNavigate && event.pointerType === "mouse") setOpen(null);
      }}
      onBlur={(event) => {
        if (!event.currentTarget.contains(event.relatedTarget)) setOpen(null);
      }}
      onKeyDown={(event) => {
        if (open && event.key === "Escape") {
          setOpen(null);
          toggle.current?.focus();
        }
      }}
    >
      <div className={`flex items-center rounded-xl text-sm font-medium xl:font-bold xl:uppercase ${active ? "text-orange-500 max-xl:bg-orange-500/10" : "text-gray-700 dark:text-gray-300 xl:text-gray-800 xl:dark:text-gray-200"}`}>
        <Link
          href="/leaderboard"
          onClick={navigate}
          className={`flex flex-1 items-center gap-3 whitespace-nowrap rounded-xl px-3 py-2.5 transition-colors hover:text-orange-500 xl:gap-1.5 xl:p-0 ${active ? "xl:underline decoration-orange-500 decoration-2 underline-offset-4" : ""}`}
        >
          <BarChart3 className="size-4" />
          {label}
        </Link>
        <button
          ref={toggle}
          type="button"
          aria-label="Toggle leaderboard menu"
          aria-expanded={!!open}
          onClick={() => setOpen(open === "expanded" ? null : "expanded")}
          className="grid size-10 cursor-pointer place-items-center rounded-xl hover:text-orange-500 xl:size-6"
        >
          <ChevronDown className={`size-4 xl:size-3 xl:opacity-50 ${open ? "rotate-180" : ""}`} />
        </button>
      </div>
      {open && (
        <div className="xl:absolute xl:left-1/2 xl:top-full xl:z-50 xl:-translate-x-1/2 xl:pt-3">
          <div className="xl:w-44 xl:rounded-2xl xl:bg-paper-2/95 xl:p-2 xl:shadow-xl xl:shadow-black/10 xl:backdrop-blur-2xl xl:animate-[scaleIn_0.15s_ease-out] xl:dark:shadow-black/30">
            {leaderboards.map(({ href, label }) => (
              <Link
                key={href}
                href={href}
                onClick={navigate}
                aria-current={isCurrentBoard(pathname, href) ? "page" : undefined}
                className="block rounded-xl py-2 pl-10 pr-3 text-sm font-medium text-gray-700 transition-colors hover:bg-paper aria-[current=page]:bg-orange-500/10 aria-[current=page]:text-orange-500 dark:text-gray-200 xl:px-3 xl:py-2.5 xl:font-bold"
              >
                {label}
              </Link>
            ))}
          </div>
        </div>
      )}
    </div>
  );
}

export default function LeaderboardSwitcher() {
  const pathname = usePathname();

  return (
    <nav
      aria-label="Leaderboards"
      key={pathname}
      className="flex flex-wrap items-center justify-center gap-x-4 gap-y-3 text-xs font-bold font-mc animate-in sm:text-xl md:text-2xl lg:text-[2rem] xl:text-[2.5rem]"
    >
      {leaderboards.map(({ href, label }, index) => (
        <Fragment key={href}>
          {index > 0 && (
            <span aria-hidden className="hidden font-normal text-gray-300 dark:text-gray-700 sm:inline">/</span>
          )}
          {isCurrentBoard(pathname, href) ? (
            <h1 aria-current="page" className="text-orange-500 max-sm:order-last max-sm:basis-full max-sm:text-[min(8vw,2.25rem)]">
              {label}
            </h1>
          ) : (
            <Link href={href} className="text-gray-500 transition-colors hover:text-orange-500 sm:text-gray-400 dark:text-gray-400 sm:dark:text-gray-500">
              {label}
            </Link>
          )}
        </Fragment>
      ))}
    </nav>
  );
}
