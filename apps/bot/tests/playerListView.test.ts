import { describe, expect, test } from "bun:test";
import {
  generatePlayerListImage,
  parseMinecraftText,
  type OnlinePlayers,
} from "../src/utils/playerListView.js";

describe("generatePlayerListImage", () => {
  test("generates a tablist png", async () => {
    const image = await generatePlayerListImage(
      {
        count: 1,
        players: [player("Steve", "survival")],
      },
      { fetchAvatars: false },
    );

    expect(image.subarray(0, 8)).toEqual(
      Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
    );
  });
});

test("parses legacy nickname formatting without rendering format codes", () => {
  expect(parseMinecraftText("§x§3§c§8§f§3§6§l§o§n§mB")).toEqual([
    {
      text: "B",
      color: "#3c8f36",
      bold: true,
      underline: true,
      strikethrough: true,
      italic: true,
    },
  ]);
});

test("parses ampersand hex nicknames without rendering colour codes", () => {
  expect(parseMinecraftText("&l&#FaF216G&#12Ab34o")).toEqual([
    {
      text: "G",
      color: "#faf216",
      bold: false,
      underline: false,
      strikethrough: false,
      italic: false,
    },
    {
      text: "o",
      color: "#12ab34",
      bold: false,
      underline: false,
      strikethrough: false,
      italic: false,
    },
  ]);
});

function player(username: string, server: string) {
  return {
    username,
    uuid: `${username}-uuid`,
    nickname: null,
    nickname_raw: null,
    ping: 42,
    server,
  };
}

test("gradient spacing counts visible Unicode characters and preserves style boundaries", () => {
  const parsed = parseMinecraftText("<gradient:#000000:#fefefe>&lA👾&rB</gradient>C");
  expect(parsed.map(({ text, color, bold }) => [text, color, bold])).toEqual([
    ["A", "#000000", true],
    ["👾", "#7f7f7f", true],
    ["B", "#fefefe", false],
    ["C", "#ffffff", false],
  ]);
});

test("mixed expanded colour markers do not swallow the unrecognised prefix", () => {
  const parsed = parseMinecraftText("§x§1&2§3§4§5§6test");
  expect(parsed.map(segment => segment.text).join("")).toBe("§xtest");
  expect(parsed.at(-1)?.color).toBe("#ffaa00");
});
