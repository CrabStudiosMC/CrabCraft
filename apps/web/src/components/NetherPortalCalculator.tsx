"use client";

import { useState, type ClipboardEvent } from "react";
import { ArrowLeftRight, Info, AlertTriangle, Link2 } from "lucide-react";
import { parsePortalCoordinates } from "@/data/portal-coordinates";
import { SettingsPanel, ToolHeader, trackTool, useToolSettings } from "./Calculator";
import Squircle from "./Squircle";

const DEFAULTS = { overworldX: 0, overworldZ: 0 };
const AXES = ["overworldX", "overworldZ"] as const;

function restore({ overworldX, overworldZ }: Record<string, unknown>) {
  return {
    overworldX: typeof overworldX === "number" ? overworldX : 0,
    overworldZ: typeof overworldZ === "number" ? overworldZ : 0,
  };
}

// Two minus signs cancel. Preserve a lone minus sign while the field is focused.
function sanitize(raw: string) {
  const digits = raw.replace(/\D/g, "");
  return (raw.split("-").length % 2 === 0 ? "-" : "") + digits;
}

export default function NetherPortalCalculator() {
  const [position, update, reset] = useToolSettings("crabcraft-nether-portal", DEFAULTS, restore);
  const [edit, setEdit] = useState<{ field: string; value: string } | null>(null);

  function paste(event: ClipboardEvent<HTMLInputElement>, scale: number) {
    const coordinates = parsePortalCoordinates(event.clipboardData.getData("text"));
    if (!coordinates) return;

    event.preventDefault();
    trackTool("portal-calculator", "paste-coordinates");
    setEdit(null);
    update({ overworldX: coordinates.x * scale, overworldZ: coordinates.z * scale });
  }

  function dimension(name: string, scale: number, color: string) {
    return (
      <div className="flex-1">
        <div className="text-center mb-3">
          <span className={`inline-block px-3 py-1 rounded-lg text-sm font-bold ${color}`}>{name}</span>
        </div>
        <div className="space-y-3">
          {AXES.map(axis => {
            const field = `${name} ${axis.at(-1)}`;
            return (
              <label key={axis} className="flex items-center bg-gray-100 dark:bg-white/10 rounded-lg px-3 py-2 focus-within:ring-2 focus-within:ring-orange-500/50">
                <span className="text-sm font-bold text-gray-400 dark:text-gray-500 mr-2 select-none">{axis.at(-1)}</span>
                <input
                  type="text"
                  inputMode="numeric"
                  aria-label={field}
                  value={edit?.field === field ? edit.value : Math.floor(position[axis] / scale)}
                  onChange={event => {
                    trackTool("portal-calculator", "edit-coordinates");
                    const value = sanitize(event.target.value);
                    setEdit({ field, value });
                    update({ [axis]: (Number(value) || 0) * scale });
                  }}
                  onPaste={event => paste(event, scale)}
                  onBlur={() => setEdit(null)}
                  className="w-full text-sm font-bold bg-transparent text-gray-700 dark:text-gray-200 outline-none"
                />
              </label>
            );
          })}
        </div>
      </div>
    );
  }

  return (
    <div className="pt-24 pb-16">
      <div className="container mx-auto px-4 max-w-4xl">
        <ToolHeader title="Portal Coordinates" subtitle="Convert coordinates between the Overworld and Nether" />
        <SettingsPanel title="Coordinates" coordinates className="mb-6" onReset={() => { setEdit(null); reset(); }}>
          <div className="flex flex-col sm:flex-row items-stretch sm:items-center gap-4">
            {dimension("Overworld", 1, "bg-green-500/10 text-green-600 dark:text-green-400")}
            <div className="flex items-center justify-center sm:mt-8">
              <div className="p-2 rounded-full bg-orange-500/10">
                <ArrowLeftRight className="w-5 h-5 text-orange-500 rotate-90 sm:rotate-0" />
              </div>
            </div>
            {dimension("Nether", 8, "bg-red-500/10 text-red-500 dark:text-red-400")}
          </div>
          <p className="mt-4 text-center text-xs text-gray-400 dark:text-gray-500">
            1 Nether block = 8 Overworld blocks
          </p>
        </SettingsPanel>

        {/* Info Cards */}
        <div className="grid gap-4 grid-cols-1 sm:grid-cols-2">
          <Squircle
            cornerRadius={24}
            className="p-5 bg-paper-2 shadow-sm animate-in sm:col-span-2"
            style={{ animationDelay: "0.15s" }}
          >
            <div className="flex items-center gap-2 mb-3">
              <div className="p-1.5 rounded-lg bg-blue-500/10">
                <Info className="w-4 h-4 text-blue-500" />
              </div>
              <h2 className="text-sm font-bold text-gray-700 dark:text-gray-300">
                How Portal Linking Works
              </h2>
            </div>
            <p className="text-sm text-gray-600 dark:text-gray-400 leading-relaxed">
              Divide your Overworld X and Z by 8 to get the matching Nether
              spot. <strong>Height (Y) stays the same</strong> and is never
              divided. When you step through a portal, the game looks for the
              nearest existing portal nearby. It searches{" "}
              <strong>16 blocks</strong> around you in the Nether, or{" "}
              <strong>128 blocks</strong> in the Overworld.
            </p>
          </Squircle>

          <Squircle
            cornerRadius={24}
            className="p-5 bg-paper-2 shadow-sm animate-in"
            style={{ animationDelay: "0.2s" }}
          >
            <div className="flex items-center gap-2 mb-3">
              <div className="p-1.5 rounded-lg bg-green-500/10">
                <Link2 className="w-4 h-4 text-green-500" />
              </div>
              <h2 className="text-sm font-bold text-gray-700 dark:text-gray-300">
                Forced Linking
              </h2>
            </div>
            <p className="text-sm text-gray-600 dark:text-gray-400 leading-relaxed">
              Build your Nether-side portal at the exact coordinates this
              calculator gives you. If you&apos;re even a few blocks off, the
              game might connect you to a completely different portal instead.
            </p>
          </Squircle>

          <Squircle
            cornerRadius={24}
            className="p-5 bg-paper-2 shadow-sm animate-in"
            style={{ animationDelay: "0.25s" }}
          >
            <div className="flex items-center gap-2 mb-3">
              <div className="p-1.5 rounded-lg bg-amber-500/10">
                <AlertTriangle className="w-4 h-4 text-amber-500" />
              </div>
              <h2 className="text-sm font-bold text-gray-700 dark:text-gray-300">
                Common Mistakes
              </h2>
            </div>
            <ul className="text-sm text-gray-600 dark:text-gray-400 leading-relaxed space-y-1.5">
              <li className="flex gap-2">
                <span className="text-gray-400 select-none">&bull;</span>
                Placing Overworld portals too close together, they&apos;ll end up sharing the same Nether portal
              </li>
              <li className="flex gap-2">
                <span className="text-gray-400 select-none">&bull;</span>
                Forgetting that height matters, portals at different Y levels can link to completely different places
              </li>
            </ul>
          </Squircle>
        </div>
      </div>
    </div>
  );
}
