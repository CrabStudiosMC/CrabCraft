import { expect, test } from "bun:test";
import { existsSync } from "node:fs";
import velocityRegistry from "../../minecraft/velocity/src/main/resources/advancements.json";
import webRegistry from "../src/data/advancements.json";

test("the player profile and Velocity track the same Java advancements", () => {
  const definitions = webRegistry.map(({ icon, ...definition }) => {
    expect(existsSync(new URL(`../public${icon}`, import.meta.url)), icon).toBeTrue();
    return definition;
  });
  expect(definitions).toEqual(velocityRegistry);
  expect(definitions).toContainEqual({
    id: "minecraft:adventure/what_goes_around_comes_around",
    name: "What Goes Around Comes Around",
    description: "Kill a Frostbite using an Ice Ball",
    category: "adventure",
  });
});
