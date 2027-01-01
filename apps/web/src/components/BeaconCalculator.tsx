"use client";

import { Boxes, Package, Sparkles } from "lucide-react";
import PixelIcon from "./PixelIcon";
import { DetailPanel, Metric, Results, SettingsPanel, ToolHeader, trackTool, useToolSettings } from "./Calculator";

const MATERIALS = [
  { name: "Iron", itemName: "Iron Ingots", texture: "/minecraft/item/iron_ingot.png" },
  { name: "Gold", itemName: "Gold Ingots", texture: "/minecraft/item/gold_ingot.png" },
  { name: "Emerald", itemName: "Emeralds", texture: "/minecraft/item/emerald.png" },
  { name: "Diamond", itemName: "Diamonds", texture: "/minecraft/item/diamond.png" },
  { name: "Netherite", itemName: "Netherite Ingots", texture: "/minecraft/item/netherite_ingot.png" },
];

const LEVELS = [
  { level: 1, layers: [3], blocks: 9, range: 20 },
  { level: 2, layers: [5, 3], blocks: 34, range: 30 },
  { level: 3, layers: [7, 5, 3], blocks: 83, range: 40 },
  { level: 4, layers: [9, 7, 5, 3], blocks: 164, range: 50 },
];

const DEFAULTS = { level: 4, material: "Iron" };

function restore(saved: Record<string, unknown>) {
  return {
    level: LEVELS.find(entry => entry.level === saved.level)?.level ?? DEFAULTS.level,
    material: MATERIALS.find(entry => entry.name === saved.material)?.name ?? DEFAULTS.material,
  };
}

function compactStackText(items: number) {
  const stacks = Math.floor(items / 64);
  const loose = items % 64;
  if (stacks === 0) return `${loose}i`;
  if (loose === 0) return `${stacks}s`;
  return `${stacks}s ${loose}i`;
}

export default function BeaconCalculator() {
  const [{ level, material }, update, reset] =
    useToolSettings("crabcraft-beacon-calculator", DEFAULTS, restore);
  const selected = LEVELS[level - 1];
  const selectedMaterial = MATERIALS.find(entry => entry.name === material) ?? MATERIALS[0];
  const materialItems = selected.blocks * 9;

  return (
    <div className="pt-24 pb-16">
      <div className="container mx-auto px-4 max-w-5xl">
        <ToolHeader title="Beacon Calculator" subtitle="Plan beacon pyramid blocks, items, layers, and range" />
        <div className="grid grid-cols-1 lg:grid-cols-3 gap-6">
          <SettingsPanel title="Pyramid" onReset={reset}>
            <div className="space-y-4">
              <div>
                <span className="block text-sm font-bold text-gray-600 dark:text-gray-400 mb-1.5">
                  Beacon Level
                </span>
                <div className="grid grid-cols-4 gap-1">
                  {LEVELS.map((entry) => (
                    <button
                      key={entry.level}
                      onClick={() => {
                        update({ level: entry.level });
                        trackTool("beacon-calculator", "select-level");
                      }}
                      className={`py-2 rounded-xl text-sm font-bold cursor-pointer transition-colors ${
                        level === entry.level
                          ? "bg-orange-500 text-white"
                          : "bg-gray-100 dark:bg-white/10 text-gray-600 dark:text-gray-400 hover:bg-gray-200 dark:hover:bg-white/20"
                      }`}
                    >
                      {entry.level}
                    </button>
                  ))}
                </div>
              </div>

              <div>
                <span className="block text-sm font-bold text-gray-600 dark:text-gray-400 mb-1.5">
                  Material
                </span>
                <div className="grid grid-cols-1 gap-2">
                  {MATERIALS.map((entry) => (
                    <button
                      key={entry.name}
                      onClick={() => {
                        update({ material: entry.name });
                        trackTool("beacon-calculator", "select-material");
                      }}
                      className={`flex items-center justify-between rounded-xl px-3 py-2 text-sm font-bold cursor-pointer transition-colors ${
                        material === entry.name
                          ? "bg-orange-500 text-white"
                          : "bg-gray-100 dark:bg-white/10 text-gray-600 dark:text-gray-400 hover:bg-gray-200 dark:hover:bg-white/20"
                      }`}
                    >
                      <span>{entry.name}</span>
                      <PixelIcon
                        src={entry.texture}
                        size={24}
                      />
                    </button>
                  ))}
                </div>
              </div>
            </div>
          </SettingsPanel>
          <div className="lg:col-span-2 space-y-6">
            <Results label={`Level ${level} Beacon`} value={`${selected.blocks} ${material} Blocks`}>
              <Metric truncate icon={<Boxes className="w-5 h-5 text-orange-500 mb-2" />} label="Blocks" value={selected.blocks} />
              <Metric truncate icon={<PixelIcon src={selectedMaterial.texture} size={24} className="mb-2" />}
                label={selectedMaterial.itemName} value={materialItems}
              />
              <Metric truncate icon={<Sparkles className="w-5 h-5 text-blue-500 mb-2" />} label="Block Range" value={selected.range} />
              <Metric truncate icon={<Package className="w-5 h-5 text-purple-500 mb-2" />} label="Stacks" value={compactStackText(materialItems)} />
            </Results>
            <DetailPanel icon={Boxes} title="Layer Preview">
              <div className="flex flex-col-reverse items-center gap-2">
                {selected.layers.map((size) => (
                  <div
                    key={size}
                    className="rounded-xl bg-orange-500 text-white text-xs font-bold py-2 text-center shadow-sm"
                    style={{ width: `${(size / 9) * 100}%` }}
                  >
                    {size}x{size} ({size * size})
                  </div>
                ))}
              </div>
            </DetailPanel>
          </div>
        </div>
      </div>
    </div>
  );
}
