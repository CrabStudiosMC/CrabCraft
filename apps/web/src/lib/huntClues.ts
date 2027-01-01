type ClueKind = "data" | "destruction" | "redstone" | "shape" | "world" | "behaviour";
export type HuntClue = { kind: ClueKind; label: string; text: string };
export type HuntPuzzle = { answer: string; clues: readonly HuntClue[] };
export type ClueTexts = Six<string>;
type Six<T> = readonly [T, T, T, T, T, T];

export function clue(kind: ClueKind, label: string, text: string): HuntClue {
  return { kind, label, text };
}

// A template fixes both the number and order of clues at compile time.
export function clueTemplate(...slots: Six<[ClueKind, string]>) {
  return (texts: ClueTexts): HuntClue[] =>
    texts.map((text, index) => clue(...slots[index], text));
}
