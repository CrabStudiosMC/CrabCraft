const medals = [
  { color: "text-yellow-500", suffix: "st" },
  { color: "text-gray-400", suffix: "nd" },
  { color: "text-amber-600", suffix: "rd" },
];
const normal = { color: "text-gray-400 dark:text-gray-500", suffix: "th" };

export default function Rank({ rank, className = "" }: { rank: number; className?: string }) {
  const { color, suffix } = medals[rank - 1] ?? normal;
  return <span className={`${className} text-sm font-bold ${color}`}>{rank}{suffix}</span>;
}
