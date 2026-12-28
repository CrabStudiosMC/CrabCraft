import { expect, test } from "bun:test";
import { buildSeasonAccessMessage, SEASON_PLAY_BUTTON_ID } from "../src/utils/seasonAccess.js";

test("season access pairs 26.4.1 instructions with the role granted by the button", () => {
  const panel = buildSeasonAccessMessage("123456789012345678");
  expect(panel.content).toContain("Minecraft Java Edition 26.4.1");
  expect(panel.content).toContain("<@&123456789012345678>");
  expect(panel.content).not.toMatch(/26\.1\.2|26\.2\b/);
  expect(panel.components[0].toJSON().components[0]).toMatchObject({
    custom_id: SEASON_PLAY_BUTTON_ID,
    label: "Play S7",
  });
  expect(buildSeasonAccessMessage("").content).not.toContain("<@&");
});
