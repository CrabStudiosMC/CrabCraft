import blockCatalogue from "@/data/block-hunt-blocks.json";
import itemCatalogue from "@/data/item-hunt-items.json";
import mobCatalogue from "@/data/mob-hunt-mobs.json";

export const HUNT_KINDS = ["block", "item", "mob"] as const;
export type HuntKind = (typeof HUNT_KINDS)[number];

export const HUNT_ATLAS_COLUMNS = 32;
export const HUNT_ATLAS_CELL_SIZE = 32;

export type HuntEntry = {
  id: string;
  name: string;
  aliases: string[];
  article: string;
  sprite: number;
};

type HuntCatalogue = {
  version: string;
  source: string;
  sourceRevision: number;
  entries: HuntEntry[];
};

export function normaliseHuntGuess(value: string): string {
  return value.trim().replace(/\s+/g, " ").toLocaleLowerCase("en-GB");
}

function indexCatalogue(catalogue: HuntCatalogue) {
  const lookup = new Map<string, HuntEntry>();
  const entries = catalogue.entries.map((entry) => {
    const terms = [entry.name, ...entry.aliases].map(normaliseHuntGuess);
    for (const name of terms) lookup.set(name, entry);
    return { entry, terms };
  });
  return { catalogue, lookup, entries };
}

const catalogues = {
  block: indexCatalogue(blockCatalogue),
  item: indexCatalogue(itemCatalogue),
  mob: indexCatalogue(mobCatalogue),
};

export function getHuntCatalogue(kind: HuntKind): HuntCatalogue {
  return catalogues[kind].catalogue;
}

export function getHuntEntry(kind: HuntKind, name: string): HuntEntry | undefined {
  return catalogues[kind].lookup.get(normaliseHuntGuess(name));
}

export function searchHuntEntries(
  kind: HuntKind,
  value: string,
  limit = 8,
): HuntEntry[] {
  const query = normaliseHuntGuess(value);
  if (!query) return [];

  const startsWith: HuntEntry[] = [];
  const includes: HuntEntry[] = [];
  for (const { entry, terms } of catalogues[kind].entries) {
    if (terms.some((term) => term.startsWith(query))) {
      startsWith.push(entry);
      if (startsWith.length === limit) return startsWith;
    } else if (terms.some((term) => term.includes(query))) {
      includes.push(entry);
    }
  }
  return [...startsWith, ...includes].slice(0, limit);
}
