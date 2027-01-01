import type { Application } from "@crabcraft/shared/types";

type Status = Application["status"];
const colours: Record<string, string> = {
  accepted: "bg-green-500/20 text-green-400",
  pending: "bg-yellow-500/20 text-yellow-400",
  denied: "bg-red-500/20 text-red-400",
  cancelled: "bg-zinc-500/20 text-zinc-400",
} satisfies Record<Status, string>;

export default function ApplicationStatus({ status, compact }: { status: string; compact?: boolean }) {
  const size = compact ? "px-2 py-0.5 font-medium" : "inline-flex items-center px-3 py-1 font-bold";
  return (
    <span className={`rounded-full text-xs ${size} ${colours[status] ?? colours.cancelled}`}>
      {status.charAt(0).toUpperCase() + status.slice(1)}
    </span>
  );
}
