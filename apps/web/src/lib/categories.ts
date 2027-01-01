function category(label: string, prefixes: string[], exact: string[] = []) {
  const names = new Set(exact);
  return { label, prefixes, match: (key: string) =>
    names.has(key) || prefixes.some((prefix) => key.startsWith(prefix)) };
}

export const CATEGORIES = [
  category("Combat", ["kill_", "killed_by_"], [
    "damage_dealt", "damage_taken", "damage_shield", "use_totem", "win_raid", "trigger_raid",
  ]),
  category("Mining", ["mine_"]),
  category("Building", ["place_"]),
  category("Crafting", ["craft_"]),
  category("Food", ["eat_", "drink_", "harvest_", "collect_"]),
  category("Movement", ["ride_"], [
    "walk", "sprint", "swim", "aviate", "climb", "fall", "crouch", "jump", "dive", "walk_on_water",
  ]),
  category("Interaction", ["interact_", "use_"], [
    "open_container", "trade", "enchant", "breed", "sleep", "ring_bell", "pot_flower", "noteblock", "play_record",
  ]),
];

const prefixes = CATEGORIES.flatMap((group) => group.prefixes);

export function categorise<T extends { key: string }>(items: T[]): Record<string, T[]> {
  // Insertion order determines the tab order, regardless of the order of awards.
  const buckets = new Map<string, T[]>(CATEGORIES.map(({ label }) => [label, []]));
  buckets.set("Other", []);
  for (const item of items) {
    const label = CATEGORIES.find(({ match }) => match(item.key))?.label ?? "Other";
    buckets.get(label)?.push(item);
  }
  return Object.fromEntries([...buckets].filter(([, entries]) => entries.length));
}

export function fallbackTitle(key: string): string {
  const prefix = prefixes.find((value) => key.startsWith(value));
  return key.slice(prefix?.length)
    .split("_")
    .map((w) => w.charAt(0).toUpperCase() + w.slice(1))
    .join(" ");
}

type Localization = Record<string, string> | null;

export function getTitle(key: string, loc: Localization): string {
  return loc?.[`award.${key}.title`] || fallbackTitle(key);
}

export function getDesc(key: string, loc: Localization): string | null {
  return loc?.[`award.${key}.desc`] || null;
}
