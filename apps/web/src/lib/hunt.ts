import {
  BLOCK_HUNT_CLUES,
  BLOCK_HUNT_PUZZLES,
  getBlockHuntDailyNumber,
} from "@/lib/blockHunt";
import { ITEM_HUNT_PUZZLES } from "@/lib/itemHunt";
import { MOB_HUNT_PUZZLES } from "@/lib/mobHunt";
import type { HuntKind } from "@/lib/huntCatalogue";
import type { HuntPuzzle } from "@/lib/huntClues";

export type { HuntPuzzle } from "@/lib/huntClues";
export { HUNT_KINDS } from "@/lib/huntCatalogue";
export { BLOCK_HUNT_CLUES as HUNT_CLUES, getBlockHuntDailyNumber as getHuntDailyNumber };

function hunt(kind: HuntKind, name: string, description: string) {
  return {
    kind, name, description,
    singular: kind,
    plural: `${kind}s`,
    route: `/games/${kind}-hunt`,
    icon: `/textures/hunt/icons/${kind}.webp`,
  };
}

export type HuntConfig = ReturnType<typeof hunt>;
export const HUNT_CONFIG = {
  block: hunt("block", "Block Hunt", "Guess today's Minecraft block using up to six clues."),
  item: hunt("item", "Item Hunt", "Guess today's Minecraft item before all six clues are revealed."),
  mob: hunt("mob", "Mob Hunt", "Guess today's Minecraft mob before all six clues are revealed."),
};

const puzzles: Record<HuntKind, readonly HuntPuzzle[]> = {
  block: BLOCK_HUNT_PUZZLES,
  item: ITEM_HUNT_PUZZLES,
  mob: MOB_HUNT_PUZZLES,
};

export function getHuntDailyPuzzle(
  kind: HuntKind,
  date = new Date(),
): HuntPuzzle {
  const dailyNumber = getBlockHuntDailyNumber(date);
  const kindPuzzles = puzzles[kind];
  return kindPuzzles[(dailyNumber - 1) % kindPuzzles.length];
}

export function getHuntPuzzleCount(kind: HuntKind): number {
  return puzzles[kind].length;
}
