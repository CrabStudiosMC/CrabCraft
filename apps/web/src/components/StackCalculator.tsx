"use client";

import { useState } from "react";
import { Boxes, Info, Package, Users } from "lucide-react";
import {
  bounded, DetailPanel, DetailRows, formatAmount, Metric, NumberSlider,
  Results, SettingsPanel, ToolHeader, useToolSettings,
} from "./Calculator";

const MAX_ITEMS = 999_999_999;

const DEFAULTS = {
  totalItems: 3_456,
  stackSize: 64,
  builders: 1,
};

const STACK_OPTIONS = [
  { value: 64, label: "64", hint: "Most items" },
  { value: 16, label: "16", hint: "Signs, eggs" },
  { value: 1, label: "1", hint: "Tools" },
];

const INPUT_CLS =
  "w-full text-sm font-bold bg-transparent text-gray-700 dark:text-gray-200 outline-none";
const INPUT_WRAP =
  "flex items-center bg-gray-100 dark:bg-white/10 rounded-lg px-3 py-2 focus-within:ring-2 focus-within:ring-orange-500/50";

function sanitizeCount(raw: string) {
  const digits = raw.replace(/\D/g, "").slice(0, 9);
  return digits && String(Number(digits));
}

function restore(saved: Record<string, unknown>) {
  return {
    totalItems: Number(sanitizeCount(String(saved.totalItems ?? DEFAULTS.totalItems))),
    stackSize: STACK_OPTIONS.find(option => option.value === saved.stackSize)?.value ?? DEFAULTS.stackSize,
    builders: bounded(saved.builders, 1, 12),
  };
}

function formatUnit(value: number, singular: string, plural = `${singular}s`) {
  return `${formatAmount(value)} ${value === 1 ? singular : plural}`;
}

function getBreakdown(totalItems: number, stackSize: number) {
  const itemsPerShulker = stackSize * 27;
  const slots = Math.ceil(totalItems / stackSize);
  const shulkers = Math.floor(totalItems / itemsPerShulker);
  const afterShulkers = totalItems % itemsPerShulker;
  const stacks = Math.floor(afterShulkers / stackSize);
  const items = afterShulkers % stackSize;

  return {
    shulkers,
    stacks,
    items,
    slots,
    shulkersNeeded: Math.ceil(slots / 27),
    doubleChestsNeeded: Math.ceil(slots / 54),
    inventoryLoads: Math.ceil(slots / 36),
  };
}

function breakdownText(breakdown: ReturnType<typeof getBreakdown>) {
  const parts = [
    breakdown.shulkers > 0
      ? formatUnit(breakdown.shulkers, "shulker box", "shulker boxes")
      : null,
    breakdown.stacks > 0 ? formatUnit(breakdown.stacks, "stack") : null,
    breakdown.items > 0 ? formatUnit(breakdown.items, "item") : null,
  ].filter(Boolean);

  return parts.length > 0 ? parts.join(", ") : "0 items";
}

export default function StackCalculator() {
  const [{ totalItems, stackSize, builders }, update, reset] =
    useToolSettings("crabcraft-stack-calculator", DEFAULTS, restore);
  const [empty, setEmpty] = useState(false);
  const breakdown = getBreakdown(totalItems, stackSize);
  const perBuilderItems = Math.ceil(totalItems / builders);
  const perBuilderBreakdown = getBreakdown(perBuilderItems, stackSize);
  const partialSlots = breakdown.slots === 0 ? 0 : breakdown.slots % 27 || 27;
  const partialSlotIndex = totalItems % stackSize === 0 ? -1 : partialSlots - 1;

  function summary() {
    const splitText = builders > 1
      ? ` Split ${builders} ways: ${formatAmount(perBuilderItems)} each (${breakdownText(perBuilderBreakdown)}).`
      : "";
    return `${formatAmount(totalItems)} items at ${stackSize} per stack: ${breakdownText(breakdown)}.${splitText}`;
  }

  return (
    <div className="pt-24 pb-16">
      <div className="container mx-auto px-4 max-w-5xl">
        <ToolHeader title="Stack Calculator" subtitle="Convert item counts into stacks, shulkers, and storage space" />
        <div className="grid grid-cols-1 lg:grid-cols-3 gap-6">
          <SettingsPanel title="Materials" onReset={() => { setEmpty(false); reset(); }}>
            <div className="space-y-5">
              <div>
                <span className="block text-sm font-bold text-gray-600 dark:text-gray-400 mb-1.5">
                  Total Items
                </span>
                <div className={INPUT_WRAP}>
                  <input
                    type="text"
                    inputMode="numeric"
                    aria-label="Total Items"
                    value={empty ? "" : totalItems}
                    onChange={event => {
                      const clean = sanitizeCount(event.target.value);
                      setEmpty(!clean);
                      update({ totalItems: Number(clean) });
                    }}
                    className={INPUT_CLS}
                  />
                </div>
                <div className="grid grid-cols-2 gap-2 mt-2">
                  {[["Stack", 1], ["Shulker", 27]].map(([label, stacks]) => (
                    <button
                      key={label}
                      onClick={() => {
                        setEmpty(false);
                        update({ totalItems: Math.min(MAX_ITEMS, totalItems + stackSize * Number(stacks)) });
                      }}
                      className="py-2 rounded-xl bg-gray-100 dark:bg-white/10 hover:bg-gray-200 dark:hover:bg-white/20 text-gray-600 dark:text-gray-300 text-xs font-bold cursor-pointer transition-colors"
                    >
                      + {label}
                    </button>
                  ))}
                </div>
              </div>

              <div>
                <span className="block text-sm font-bold text-gray-600 dark:text-gray-400 mb-1.5">
                  Stack Size
                </span>
                <div className="grid grid-cols-3 gap-1">
                  {STACK_OPTIONS.map((option) => (
                    <button
                      key={option.value}
                      onClick={() => update({ stackSize: option.value })}
                      className={`min-h-16 rounded-xl px-2 py-2 text-center cursor-pointer transition-colors ${
                        stackSize === option.value
                          ? "bg-orange-500 text-white"
                          : "bg-gray-100 dark:bg-white/10 text-gray-600 dark:text-gray-400 hover:bg-gray-200 dark:hover:bg-white/20"
                      }`}
                    >
                      <span className="block text-lg font-bold leading-tight">
                        {option.label}
                      </span>
                      <span className="block text-[10px] font-bold opacity-70">
                        {option.hint}
                      </span>
                    </button>
                  ))}
                </div>
              </div>

              <NumberSlider label="Builders" min={1} max={12} value={builders}
                onChange={builders => update({ builders })}
              />
            </div>
          </SettingsPanel>

          <div className="lg:col-span-2 space-y-6">
            <Results label="Breakdown" value={breakdownText(breakdown)} copy={{ tool: "stack-calculator", text: summary }}>
              <Metric icon={<Package className="w-5 h-5 text-orange-500 mb-2" />} label="Slots" value={breakdown.slots} />
              <Metric icon={<Boxes className="w-5 h-5 text-green-500 mb-2" />} label="Shulkers" value={breakdown.shulkersNeeded} />
              <Metric icon={<Package className="w-5 h-5 text-blue-500 mb-2" />} label="Double Chests" value={breakdown.doubleChestsNeeded} />
              <Metric icon={<Users className="w-5 h-5 text-purple-500 mb-2" />} label="Each" value={perBuilderItems} />
            </Results>
            <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
              <DetailPanel icon={Boxes} title="Shulker Fill">
                <div className="grid grid-cols-9 gap-1">
                  {Array.from({ length: 27 }, (_, index) => {
                    const filled = index < partialSlots;
                    const partial = index === partialSlotIndex;
                    return (
                      <div
                        key={index}
                        className={`aspect-square rounded-[4px] border ${
                          filled
                            ? partial
                              ? "bg-amber-400 border-amber-500"
                              : "bg-orange-500 border-orange-600"
                            : "bg-paper border-line"
                        }`}
                      />
                    );
                  })}
                </div>
                <p className="mt-3 text-xs text-gray-500 dark:text-gray-400">
                  {breakdown.shulkersNeeded === 0
                    ? "No shulker needed"
                    : `${partialSlots} of 27 slots used in the shown shulker`}
                </p>
              </DetailPanel>
              <DetailPanel secondary icon={Info} title="Carry Plan">
                <DetailRows rows={[
                  ["Inventory trips", breakdown.inventoryLoads],
                  ["Split per builder", breakdownText(perBuilderBreakdown)],
                  ["Items per shulker", stackSize * 27],
                ]} />
              </DetailPanel>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
