import { expect, test } from "bun:test";
import { renderToStaticMarkup } from "react-dom/server";
import { restoreEnchantmentPlan } from "../src/components/EnchantmentPlanner";
import { toolInfo } from "../src/app/tools/toolInfo";
import { Podium, Standing } from "../src/components/LeaderboardStandings";

test("restoring a fishing rod validates against its own enchantments before persisting", () => {
  const selected = { luck_of_the_sea: 3, lure: 2, mending: 1 };
  expect(restoreEnchantmentPlan({
    itemKey: "fishing_rod",
    selected: { ...selected, sharpness: 5, unbreaking: "bad" },
  })).toEqual({ itemKey: "fishing_rod", selected });
});

test("a tool's canonical URL, social card and embedded app data stay in sync", () => {
  const { metadata, script } = toolInfo({
    slug: "stack-calculator", title: "Stacks", description: "Calculate stacks",
    social: "Stacks </script>", keywords: ["stack calculator"],
  });
  const html = renderToStaticMarkup(script);
  const schema = JSON.parse(html.slice(html.indexOf(">") + 1, html.lastIndexOf("</script>")));
  expect(schema.description).toBe("Stacks </script>");
  expect(html.match(/<\/script>/g)).toHaveLength(1);
  expect(schema.url).toBe("https://www.crabcraft.net/tools/stack-calculator");
  expect(metadata.alternates?.canonical).toBe(schema.url);
  expect(metadata.openGraph?.url).toBe(schema.url);
});

test("hidden podium and standings entries never render skins, names or profile links", () => {
  const player = { rank: 1, hidden: true, uuid: crypto.randomUUID(), username: "Secret", nickname: "HiddenNick" };
  const entries = [1, 2, 3].map(score => ({ player, score, detail: "pts" }));
  for (const advancements of [true, false]) {
    const html = renderToStaticMarkup(
      <>
        <Podium entries={entries} advancements={advancements} />
        <Standing player={player} advancements={advancements} index={0}>Points</Standing>
      </>,
    );
    expect(html.match(/Hidden Player/g)).toHaveLength(4);
    for (const text of [player.uuid, player.username, player.nickname, "<img", "href="]) expect(html).not.toContain(text);
  }
  expect(renderToStaticMarkup(<Podium entries={entries.slice(0, 2)} />)).toBe("");
});
