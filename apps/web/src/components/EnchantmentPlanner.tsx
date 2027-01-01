"use client";

import { useState } from "react";
import { DetailPanel, isRecord, ToolHeader, useToolSettings } from "./Calculator";
import PixelIcon from "@/components/PixelIcon";
import Squircle from "@/components/Squircle";
import {
  AlertTriangle,
  BookOpen,
  Check,
  Copy,
  Minus,
  Plus,
  RotateCcw,
  Sparkles,
  WandSparkles,
} from "lucide-react";

const STORAGE_KEY = "crabcraft-enchantment-planner";
const BOOK_ICON = "/minecraft/item/enchanted_book.png";

function enchantment(name: string, maxLevel: number, description: string, badge?: "Treasure" | "Curse") {
  return { name, maxLevel, description, badge };
}

const ENCHANTMENTS = {
  sharpness: enchantment("Sharpness", 5, "Increases melee damage against most targets."),
  smite: enchantment("Smite", 5, "Extra melee damage against undead mobs."),
  bane_of_arthropods: enchantment("Bane of Arthropods", 5, "Extra damage and slowness against arthropods."),
  sweeping_edge: enchantment("Sweeping Edge", 3, "Improves sword sweep attack damage."),
  looting: enchantment("Looting", 3, "Increases mob drop rolls."),
  fire_aspect: enchantment("Fire Aspect", 2, "Sets melee targets on fire."),
  knockback: enchantment("Knockback", 2, "Pushes hit mobs further away."),
  efficiency: enchantment("Efficiency", 5, "Speeds up block breaking."),
  fortune: enchantment("Fortune", 3, "Increases drops from many blocks."),
  silk_touch: enchantment("Silk Touch", 1, "Drops blocks in their original form."),
  power: enchantment("Power", 5, "Increases bow arrow damage."),
  punch: enchantment("Punch", 2, "Adds bow knockback."),
  flame: enchantment("Flame", 1, "Fires burning arrows."),
  infinity: enchantment("Infinity", 1, "Consumes no regular arrows while one is carried."),
  quick_charge: enchantment("Quick Charge", 3, "Reduces crossbow reload time."),
  multishot: enchantment("Multishot", 1, "Fires three projectiles at once."),
  piercing: enchantment("Piercing", 4, "Projectiles pass through entities."),
  loyalty: enchantment("Loyalty", 3, "Thrown tridents return to you."),
  riptide: enchantment("Riptide", 3, "Launches you with a trident in water or rain."),
  channeling: enchantment("Channeling", 1, "Summons lightning during thunderstorms."),
  impaling: enchantment("Impaling", 5, "Increases trident damage against aquatic mobs."),
  density: enchantment("Density", 5, "Increases mace smash damage from falling."),
  breach: enchantment("Breach", 4, "Reduces armor effectiveness against mace hits."),
  wind_burst: enchantment("Wind Burst", 3, "Launches you upward after a mace smash attack.", "Treasure"),
  lunge: enchantment("Lunge", 3, "Surges you forward after a spear attack."),
  protection: enchantment("Protection", 4, "Reduces most incoming damage."),
  fire_protection: enchantment("Fire Protection", 4, "Reduces fire and lava damage."),
  blast_protection: enchantment("Blast Protection", 4, "Reduces explosion damage and knockback."),
  projectile_protection: enchantment("Projectile Protection", 4, "Reduces arrow and projectile damage."),
  thorns: enchantment("Thorns", 3, "Sometimes damages attackers."),
  respiration: enchantment("Respiration", 3, "Extends underwater breathing time."),
  aqua_affinity: enchantment("Aqua Affinity", 1, "Removes underwater mining slowdown."),
  feather_falling: enchantment("Feather Falling", 4, "Reduces fall damage."),
  depth_strider: enchantment("Depth Strider", 3, "Increases underwater movement speed."),
  frost_walker: enchantment("Frost Walker", 2, "Freezes water beneath your feet.", "Treasure"),
  soul_speed: enchantment("Soul Speed", 3, "Increases speed on soul sand and soul soil.", "Treasure"),
  swift_sneak: enchantment("Swift Sneak", 3, "Increases movement speed while sneaking.", "Treasure"),
  unbreaking: enchantment("Unbreaking", 3, "Improves item durability."),
  mending: enchantment("Mending", 1, "Uses XP to repair durability.", "Treasure"),
  curse_of_vanishing: enchantment("Curse of Vanishing", 1, "Item disappears when you die.", "Curse"),
  curse_of_binding: enchantment("Curse of Binding", 1, "Armor cannot be removed normally.", "Curse"),
  luck_of_the_sea: enchantment("Luck of the Sea", 3, "Improves fishing treasure odds."),
  lure: enchantment("Lure", 3, "Shortens the wait between fish bites."),
};

type EnchantmentId = keyof typeof ENCHANTMENTS;
type Selection = Partial<Record<EnchantmentId, number>>;

const MELEE = ["sharpness", "smite", "bane_of_arthropods"] as const;
const MINING = ["efficiency", "fortune", "silk_touch"] as const;
const PROTECTION = ["protection", "fire_protection", "blast_protection", "projectile_protection"] as const;

// Each group is mutually exclusive. Riptide excludes each of the two other
// trident enchantments, but those two can still be combined.
const CONFLICTS: readonly (readonly EnchantmentId[])[] = [
  [...MELEE, "density", "breach"], PROTECTION, ["silk_touch", "fortune"],
  ["infinity", "mending"], ["multishot", "piercing"], ["loyalty", "riptide"],
  ["channeling", "riptide"], ["depth_strider", "frost_walker"],
];

function conflictsWith(a: EnchantmentId, b: EnchantmentId) {
  return a !== b && CONFLICTS.some(group => group.includes(a) && group.includes(b));
}

const DURABILITY = ["unbreaking", "mending"] as const;
const ARMOR = ["thorns", ...DURABILITY, "curse_of_binding"] as const;

function itemPreset(
  key: string, name: string, texture: string,
  available: readonly EnchantmentId[], recommended: readonly EnchantmentId[],
) {
  const enchantments: EnchantmentId[] = [...available, "curse_of_vanishing"];
  return { key, name, icon: `/minecraft/item/${texture}.png`, enchantments, recommended };
}

const ITEMS = [
  itemPreset("sword", "Sword", "diamond_sword",
    [...MELEE, "sweeping_edge", "looting", "fire_aspect", "knockback", ...DURABILITY],
    ["sharpness", "sweeping_edge", "looting", ...DURABILITY]),
  itemPreset("axe", "Axe", "diamond_axe",
    [...MELEE, ...MINING, ...DURABILITY],
    ["efficiency", "sharpness", "fortune", ...DURABILITY]),
  itemPreset("pickaxe", "Pickaxe", "diamond_pickaxe",
    [...MINING, ...DURABILITY],
    ["efficiency", "fortune", ...DURABILITY]),
  itemPreset("shovel", "Shovel", "diamond_shovel",
    [...MINING, ...DURABILITY],
    ["efficiency", "silk_touch", ...DURABILITY]),
  itemPreset("hoe", "Hoe", "diamond_hoe",
    [...MINING, ...DURABILITY],
    ["efficiency", "fortune", ...DURABILITY]),
  itemPreset("bow", "Bow", "bow",
    ["power", "punch", "flame", "infinity", "mending", "unbreaking"],
    ["power", "flame", "infinity", "unbreaking"]),
  itemPreset("crossbow", "Crossbow", "crossbow",
    ["quick_charge", "multishot", "piercing", ...DURABILITY],
    ["quick_charge", "multishot", ...DURABILITY]),
  itemPreset("trident", "Trident", "trident",
    ["loyalty", "riptide", "channeling", "impaling", ...DURABILITY],
    ["loyalty", "channeling", "impaling", ...DURABILITY]),
  itemPreset("mace", "Mace", "mace",
    ["density", "breach", "smite", "bane_of_arthropods", "wind_burst", ...DURABILITY],
    ["density", "wind_burst", ...DURABILITY]),
  itemPreset("spear", "Spear", "diamond_spear",
    [...MELEE, "looting", "fire_aspect", "knockback", "lunge", ...DURABILITY],
    ["sharpness", "looting", "fire_aspect", "lunge", ...DURABILITY]),
  itemPreset("helmet", "Helmet", "diamond_helmet",
    [...PROTECTION, "respiration", "aqua_affinity", ...ARMOR],
    ["protection", "respiration", "aqua_affinity", ...DURABILITY]),
  itemPreset("chestplate", "Chestplate", "diamond_chestplate",
    [...PROTECTION, ...ARMOR],
    ["protection", ...DURABILITY]),
  itemPreset("leggings", "Leggings", "diamond_leggings",
    [...PROTECTION, "swift_sneak", ...ARMOR],
    ["protection", "swift_sneak", ...DURABILITY]),
  itemPreset("boots", "Boots", "diamond_boots",
    [...PROTECTION, "feather_falling", "depth_strider", "frost_walker", "soul_speed", ...ARMOR],
    ["protection", "feather_falling", "depth_strider", "soul_speed", ...DURABILITY]),
  itemPreset("elytra", "Elytra", "elytra",
    [...DURABILITY, "curse_of_binding"],
    [...DURABILITY]),
  itemPreset("fishing_rod", "Fishing Rod", "fishing_rod",
    ["luck_of_the_sea", "lure", ...DURABILITY],
    ["luck_of_the_sea", "lure", ...DURABILITY]),
];

const DEFAULTS: { itemKey: string; selected: Selection } = { itemKey: ITEMS[0].key, selected: {} };
const itemFor = (key: unknown) => ITEMS.find(entry => entry.key === key) ?? ITEMS[0];

export function restoreEnchantmentPlan(saved: Record<string, unknown>) {
  const item = itemFor(saved.itemKey);
  const selected: Selection = {};
  if (isRecord(saved.selected)) {
    for (const [key, level] of Object.entries(saved.selected)) {
      const id = item.enchantments.find(id => id === key);
      if (id && typeof level === "number") selected[id] = level;
    }
  }
  return { itemKey: item.key, selected };
}

function toRoman(level: number) {
  return ["", "I", "II", "III", "IV", "V"][level] ?? String(level);
}

export default function EnchantmentPlanner() {
  const [{ itemKey, selected }, update] = useToolSettings(STORAGE_KEY, DEFAULTS, restoreEnchantmentPlan);
  const [copiedCommand, setCopiedCommand] = useState<string | null>(null);
  const item = itemFor(itemKey);
  const selectedEntries = Object.entries(selected).map(([key, level]) => {
    // Keys come only from the selected item's validated enchantments.
    const id = key as EnchantmentId;
    return { id, enchantment: ENCHANTMENTS[id], level };
  });
  const commands = selectedEntries.map(({ id, level }) => `/enchant @s minecraft:${id} ${level}`);
  const enchantmentColumns = [0, 1].map(column => item.enchantments.filter((_, i) => i % 2 === column));

  function toggleEnchantment(id: EnchantmentId) {
    const next = { ...selected };
    if (next[id]) delete next[id];
    else {
      for (const other of item.enchantments) {
        if (conflictsWith(id, other)) delete next[other];
      }
      next[id] = ENCHANTMENTS[id].maxLevel;
    }
    update({ selected: next });
  }

  function setLevel(id: EnchantmentId, level: number) {
    const value = Math.max(1, Math.min(ENCHANTMENTS[id].maxLevel, level));
    update({ selected: { ...selected, [id]: value } });
  }

  function applyRecommended() {
    const selected: Selection = {};
    for (const id of item.recommended) selected[id] = ENCHANTMENTS[id].maxLevel;
    update({ selected });
  }

  function copyCommand(command: string) {
    navigator.clipboard.writeText(command);
    setCopiedCommand(command);
    setTimeout(() => {
      setCopiedCommand(current => current === command ? null : current);
    }, 1500);
  }

  function renderEnchantmentCard(id: EnchantmentId) {
    const enchantment = ENCHANTMENTS[id];
    const activeLevel = selected[id];
    const replacing = activeLevel ? [] : selectedEntries
      .filter(entry => conflictsWith(id, entry.id))
      .map(entry => entry.enchantment.name);

    return (
      <div
        key={id}
        role="button"
        tabIndex={0}
        aria-pressed={Boolean(activeLevel)}
        onClick={() => toggleEnchantment(id)}
        onKeyDown={(event) => {
          if (event.key === "Enter" || event.key === " ") {
            event.preventDefault();
            toggleEnchantment(id);
          }
        }}
        className={`rounded-2xl border p-4 cursor-pointer transition-colors ${
          activeLevel
            ? "bg-orange-500/10 border-orange-500/40"
            : "bg-paper border-transparent hover:border-orange-500/30"
        }`}
      >
        <div className="flex items-start gap-3">
          <PixelIcon
            src={BOOK_ICON}
            size={32}
          />
          <div className="min-w-0 flex-1">
            <div className="flex items-start justify-between gap-2">
              <h3 className="text-sm font-bold text-gray-800 dark:text-gray-100">
                {enchantment.name}
              </h3>
              <span className="shrink-0 text-xs font-bold text-gray-400">
                {enchantment.maxLevel === 1
                  ? "Max"
                  : `I-${toRoman(enchantment.maxLevel)}`}
              </span>
            </div>
            <p className="mt-1 text-xs leading-relaxed text-gray-500 dark:text-gray-400">
              {enchantment.description}
            </p>
          </div>
        </div>

        {(enchantment.badge || replacing.length > 0) && (
          <div className="mt-3 flex flex-wrap gap-1.5">
            {enchantment.badge === "Treasure" && (
              <span className="rounded-lg bg-blue-500/10 px-2 py-1 text-[10px] font-bold text-blue-500">
                Treasure
              </span>
            )}
            {enchantment.badge === "Curse" && (
              <span className="rounded-lg bg-red-500/10 px-2 py-1 text-[10px] font-bold text-red-500">
                Curse
              </span>
            )}
            {replacing.length > 0 && (
              <span className="rounded-lg bg-amber-500/10 px-2 py-1 text-[10px] font-bold text-amber-600 dark:text-amber-400">
                Replaces {replacing.join(", ")}
              </span>
            )}
          </div>
        )}

        {activeLevel && enchantment.maxLevel > 1 && (
          <div className="mt-4 flex items-center justify-between gap-3">
            <button
              onClick={(event) => {
                event.stopPropagation();
                setLevel(id, activeLevel - 1);
              }}
              className="w-9 h-9 rounded-xl bg-paper hover:bg-line flex items-center justify-center text-gray-500 cursor-pointer transition-colors"
              aria-label={`Lower ${enchantment.name} level`}
            >
              <Minus className="w-4 h-4" />
            </button>
            <span className="text-sm font-bold text-gray-800 dark:text-gray-100">
              Level {toRoman(activeLevel)}
            </span>
            <button
              onClick={(event) => {
                event.stopPropagation();
                setLevel(id, activeLevel + 1);
              }}
              className="w-9 h-9 rounded-xl bg-paper hover:bg-line flex items-center justify-center text-gray-500 cursor-pointer transition-colors"
              aria-label={`Raise ${enchantment.name} level`}
            >
              <Plus className="w-4 h-4" />
            </button>
          </div>
        )}
      </div>
    );
  };

  return (
    <div className="pt-24 pb-16">
      <div className="container mx-auto px-4 max-w-7xl">
        <ToolHeader title="Enchantment Planner" subtitle="Build compatible Minecraft enchantment loadouts for your gear" />

        <div className="grid grid-cols-1 lg:grid-cols-[300px_1fr] gap-6 items-start">
          <Squircle
            cornerRadius={32}
            className="p-5 bg-paper-2 shadow-sm animate-in"
            style={{ animationDelay: "0.1s" }}
          >
            <div className="mb-4">
              <h2 className="text-sm font-bold text-gray-700 dark:text-gray-300">
                Item
              </h2>
            </div>

            <div className="grid grid-cols-2 gap-2">
              {ITEMS.map((entry) => (
                <button
                  key={entry.key}
                  onClick={() => update({ itemKey: entry.key, selected: {} })}
                  className={`min-h-[74px] rounded-2xl p-3 text-left cursor-pointer transition-colors ${
                    item.key === entry.key
                      ? "bg-orange-500 text-white hover:bg-orange-600"
                      : "bg-paper hover:bg-gray-100 dark:hover:bg-white/10 text-gray-700 dark:text-gray-300"
                  }`}
                >
                  <PixelIcon
                    src={entry.icon}
                    size={32}
                    className="mb-2"
                  />
                  <span className="block text-xs font-bold truncate">
                    {entry.name}
                  </span>
                </button>
              ))}
            </div>
          </Squircle>

          <div className="space-y-6">
            <Squircle
              cornerRadius={32}
              className="p-6 bg-paper-2 shadow-sm animate-in"
              style={{ animationDelay: "0.15s" }}
            >
              <div className="flex flex-col md:flex-row md:items-center justify-between gap-4">
                <div className="flex items-center gap-4 min-w-0">
                  <div className="w-14 h-14 rounded-2xl bg-paper flex items-center justify-center shrink-0">
                    <PixelIcon
                      src={item.icon}
                      size={40}
                    />
                  </div>
                  <div className="min-w-0">
                    <span className="text-sm font-bold text-gray-500 dark:text-gray-400">
                      Current Loadout
                    </span>
                    <p className="text-2xl lg:text-3xl font-bold text-gray-800 dark:text-gray-100 truncate">
                      {item.name}
                    </p>
                  </div>
                </div>

                <div className="flex flex-wrap gap-2">
                  <button
                    onClick={applyRecommended}
                    className="inline-flex items-center gap-2 rounded-xl bg-orange-500 hover:bg-orange-600 text-white font-bold px-4 py-2.5 text-sm transition-colors cursor-pointer active:scale-95"
                  >
                    <WandSparkles className="w-4 h-4" />
                    Best Set
                  </button>
                  <button
                    onClick={() => update({ selected: {} })}
                    className="inline-flex items-center gap-2 rounded-xl bg-paper hover:bg-line text-gray-700 dark:text-gray-300 font-bold px-4 py-2.5 text-sm transition-colors cursor-pointer active:scale-95"
                  >
                    <RotateCcw className="w-4 h-4" />
                    Clear
                  </button>
                </div>
              </div>

              <div className="mt-5 flex min-h-[88px] max-h-28 flex-wrap content-start items-start gap-2 overflow-y-auto pr-1 themed-scrollbar">
                {selectedEntries.length === 0 ? (
                  <span className="text-sm text-gray-500 dark:text-gray-400">
                    Pick enchantments below or start with the recommended set.
                  </span>
                ) : (
                  selectedEntries.map(({ id, enchantment, level }) => (
                    <button
                      key={id}
                      onClick={() => toggleEnchantment(id)}
                      className={`group inline-flex items-center gap-2 rounded-xl px-3 py-2 text-xs font-bold cursor-pointer transition-colors ${
                        enchantment.badge === "Curse"
                          ? "bg-red-500/10 text-red-500 hover:bg-red-500/20"
                          : "bg-orange-500/10 text-orange-500 hover:bg-orange-500/20"
                      }`}
                    >
                      <PixelIcon
                        src={BOOK_ICON}
                        size={24}
                      />
                      <span className="group-hover:line-through">
                        {enchantment.name} {enchantment.maxLevel === 1 ? "Max" : toRoman(level)}
                      </span>
                    </button>
                  ))
                )}
              </div>
            </Squircle>

            <div className="grid grid-cols-1 xl:grid-cols-[minmax(0,1fr)_380px] gap-6 items-start">
              <DetailPanel icon={BookOpen} title="Enchantments">
                <div className="grid grid-cols-1 gap-3 md:hidden">
                  {item.enchantments.map(renderEnchantmentCard)}
                </div>

                <div className="hidden md:grid md:grid-cols-2 items-start gap-3">
                  {enchantmentColumns.map((column, columnIndex) => (
                    <div
                      key={columnIndex}
                      className="space-y-3"
                    >
                      {column.map(renderEnchantmentCard)}
                    </div>
                  ))}
                </div>
              </DetailPanel>

              <DetailPanel secondary icon={Sparkles} title="Result">
                <div className="grid grid-cols-3 gap-2 mb-5">
                  <div className="rounded-2xl bg-paper p-3">
                    <p className="text-xl font-bold text-gray-800 dark:text-gray-100">
                      {selectedEntries.length}
                    </p>
                    <p className="text-[10px] font-bold text-gray-400">Chosen</p>
                  </div>
                  <div className="rounded-2xl bg-paper p-3">
                    <p className="text-xl font-bold text-gray-800 dark:text-gray-100">
                      {selectedEntries.filter(({ enchantment }) => enchantment.badge === "Treasure").length}
                    </p>
                    <p className="text-[10px] font-bold text-gray-400">Treasure</p>
                  </div>
                  <div className="rounded-2xl bg-paper p-3">
                    <p className="text-xl font-bold text-gray-800 dark:text-gray-100">
                      {selectedEntries.filter(({ enchantment }) => enchantment.badge === "Curse").length}
                    </p>
                    <p className="text-[10px] font-bold text-gray-400">Curses</p>
                  </div>
                </div>

                <div className="rounded-2xl bg-paper p-4">
                  <div className="flex items-center gap-2 mb-3">
                    <AlertTriangle className="w-4 h-4 text-green-500" />
                    <span className="text-sm font-bold text-gray-700 dark:text-gray-300">
                      Compatibility
                    </span>
                  </div>
                  <p className="text-sm leading-relaxed text-gray-500 dark:text-gray-400">
                    Incompatible picks are replaced automatically, so the shown
                    loadout stays legal for the selected item.
                  </p>
                </div>

                <div className="mt-5">
                  <div className="flex items-center justify-between gap-3 mb-2">
                    <span className="text-sm font-bold text-gray-700 dark:text-gray-300">
                      Commands
                    </span>
                  </div>

                  {commands.length === 0 ? (
                    <p className="text-sm text-gray-500 dark:text-gray-400">
                      Select enchantments to generate commands.
                    </p>
                  ) : (
                    <div className="space-y-2">
                      {commands.map((command) => (
                        <div
                          key={command}
                          className="flex min-h-12 items-center gap-2 rounded-xl bg-paper p-2"
                        >
                          <code className="min-w-0 flex-1 px-1 py-0.5 text-[11px] leading-tight text-gray-700 dark:text-gray-300 break-all">
                            {command}
                          </code>
                          <button
                            onClick={() => copyCommand(command)}
                            data-umami-event="tool-result-copied"
                            data-umami-event-tool="enchantment-planner"
                            data-umami-event-result="give-command"
                            aria-label={`Copy command ${command}`}
                            className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-lg bg-orange-500 text-white transition-colors hover:bg-orange-600 cursor-pointer"
                          >
                            {copiedCommand === command ? (
                              <Check className="w-3.5 h-3.5" />
                            ) : (
                              <Copy className="w-3.5 h-3.5" />
                            )}
                          </button>
                        </div>
                      ))}
                    </div>
                  )}
                </div>
              </DetailPanel>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
