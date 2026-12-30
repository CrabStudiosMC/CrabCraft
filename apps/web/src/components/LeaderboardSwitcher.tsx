"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { Fragment } from "react";

const leaderboards = [
  { href: "/leaderboard", label: "Awards" },
  { href: "/leaderboard/advancements", label: "Advancements" },
  { href: "/leaderboard/headhunters", label: "Head Hunters" },
];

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
          {pathname === href || (href !== "/leaderboard" && pathname.startsWith(`${href}/`)) ? (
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
