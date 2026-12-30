"use client";

import { ChevronDown, ChevronLeft, ChevronRight } from "lucide-react";
import { useRouter } from "next/navigation";
import { useTransition } from "react";

const monthLabel = new Intl.DateTimeFormat("en-GB", { month: "long", year: "numeric", timeZone: "UTC" });

export default function HeadHuntersMonth({ month, months, disabled, onLeave }: {
  month: string;
  months: string[];
  disabled?: boolean;
  onLeave?: () => boolean;
}) {
  const router = useRouter();
  const [pending, startTransition] = useTransition();
  const index = months.indexOf(month);

  if (months.length === 1) {
    return <time dateTime={month} className="font-bold">{monthLabel.format(new Date(`${month}-01T00:00:00Z`))}</time>;
  }

  function changeMonth(value: string) {
    if (onLeave && !onLeave()) return;
    startTransition(() => router.push(`?month=${value}`, { scroll: false }));
  }

  const arrow = "grid size-9 cursor-pointer place-items-center rounded-xl hover:bg-orange-500/10 hover:text-orange-600 disabled:pointer-events-none disabled:opacity-30";
  return (
    <fieldset disabled={disabled || pending} className="inline-flex items-center rounded-xl border border-line bg-paper text-xs font-bold text-foreground disabled:opacity-60 sm:text-sm">
      <button type="button" aria-label="Previous month" disabled={index === 0} onClick={() => changeMonth(months[index - 1])} className={arrow}>
        <ChevronLeft size={17} />
      </button>
      <div className="relative">
        <select
          aria-label="Month"
          value={month}
          onChange={(event) => changeMonth(event.target.value)}
          className="h-9 cursor-pointer appearance-none rounded-lg bg-paper pr-5 pl-1 text-center outline-orange-500"
        >
          {months.map((value) => (
            <option key={value} value={value}>{monthLabel.format(new Date(`${value}-01T00:00:00Z`))}</option>
          ))}
        </select>
        <ChevronDown size={14} className="pointer-events-none absolute top-1/2 right-1 -translate-y-1/2" />
      </div>
      <button type="button" aria-label="Next month" disabled={index === months.length - 1} onClick={() => changeMonth(months[index + 1])} className={arrow}>
        <ChevronRight size={17} />
      </button>
    </fieldset>
  );
}
