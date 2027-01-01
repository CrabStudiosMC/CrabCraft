"use client";

import { useMemo, useEffect, useRef } from "react";
import { Link2, Unlink2 } from "lucide-react";
import Squircle from "./Squircle";
import { bounded, NumberSlider, SettingsPanel, ToolHeader, trackTool, useToolSettings } from "./Calculator";

const MODES = ["thick", "outline", "filled"] as const;
type Mode = typeof MODES[number];
type Settings = { width: number; height: number; mode: Mode; linked: boolean };
const DEFAULTS: Settings = { width: 15, height: 15, mode: "thick", linked: true };

function restore(saved: Record<string, unknown>): Settings {
  // The original tool only stored a single diameter.
  const diameter = saved.diameter ?? DEFAULTS.width;
  return {
    width: Math.trunc(bounded(saved.width ?? diameter, 1, 128)),
    height: Math.trunc(bounded(saved.height ?? diameter, 1, 128)),
    mode: MODES.find(mode => mode === saved.mode) ?? DEFAULTS.mode,
    linked: saved.linked !== false,
  };
}

export default function CircleGenerator() {
  const [{ width, height, mode, linked }, update, reset] =
    useToolSettings("crabcraft-circle-gen", DEFAULTS, restore);

  function resize(axis: "width" | "height", value: number) {
    trackTool("circle-generator", "change-dimensions");
    const size = Math.trunc(value);
    update(linked ? { width: size, height: size } : { [axis]: size });
  }

  // Generate grid
  const { grid, blockCount } = useMemo(() => {
    const g: boolean[][] = Array.from({ length: height }, () =>
      Array(width).fill(false)
    );
    const rx = width / 2;
    const ry = height / 2;
    let count = 0;

    // Normalised ellipse test: (dx/rx)² + (dy/ry)² <= 1
    const inside = (x: number, y: number) => {
      const dx = x + 0.5 - rx;
      const dy = y + 0.5 - ry;
      return (dx * dx) / (rx * rx) + (dy * dy) / (ry * ry) <= 1;
    };

    for (let y = 0; y < height; y++) {
      for (let x = 0; x < width; x++) {
        // A neighbour outside the canvas is also outside the ellipse.
        if (!inside(x, y)) continue;
        if (mode !== "filled" && inside(x - 1, y) && inside(x + 1, y) &&
            inside(x, y - 1) && inside(x, y + 1)) continue;
        g[y][x] = true;
        count++;
      }
    }

    // Bridge diagonals on the side closer to the centre, preferring the top cell on ties.
    if (mode === "thick") {
      const distance = (x: number, y: number) =>
        ((x + 0.5 - rx) / rx) ** 2 + ((y + 0.5 - ry) / ry) ** 2;
      for (let y = 0; y < height - 1; y++) {
        const top = g[y], bottom = g[y + 1];
        for (let x = 0; x < width - 1; x++) {
          if (top[x] === top[x + 1] || top[x] !== bottom[x + 1] || top[x + 1] !== bottom[x]) continue;
          const topX = top[x] ? x + 1 : x;
          const bottomX = top[x] ? x : x + 1;
          if (distance(topX, y) <= distance(bottomX, y + 1)) top[topX] = true;
          else bottom[bottomX] = true;
          count++;
        }
      }
    }

    return { grid: g, blockCount: count };
  }, [width, height, mode]);

  // Cell size adapts to largest dimension
  const cellSize = Math.max(4, Math.min(24, Math.floor(600 / Math.max(width, height))));

  const canvasRef = useRef<HTMLCanvasElement>(null);

  // Paint canvas
  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const gap = 1;
    const cw = width * (cellSize + gap) + gap;
    const ch = height * (cellSize + gap) + gap;
    canvas.width = cw;
    canvas.height = ch;
    const ctx = canvas.getContext("2d")!;

    const dark = document.documentElement.classList.contains("dark");
    ctx.fillStyle = "rgba(128,128,128,0.15)";
    ctx.fillRect(0, 0, cw, ch);

    const bgColor = dark ? "#1a1412" : "#fbf6ee";
    const onColor = "#f97316";
    for (let y = 0; y < height; y++) {
      for (let x = 0; x < width; x++) {
        ctx.fillStyle = grid[y][x] ? onColor : bgColor;
        ctx.fillRect(
          gap + x * (cellSize + gap),
          gap + y * (cellSize + gap),
          cellSize,
          cellSize
        );
      }
    }
  }, [grid, width, height, cellSize]);

  return (
    <div className="min-h-screen pt-24 pb-16">
      <div className="container mx-auto px-4 max-w-4xl">
        <ToolHeader title="Circle Generator" subtitle="Generate pixel-perfect Minecraft circles and ovals for building" />
        <SettingsPanel title="Settings" className="mb-6" onReset={reset}>
          <div className="flex items-end gap-3 mb-4">
            <NumberSlider label="Width" min={1} max={128} value={width} onChange={v => resize("width", v)} />
            {/* Link/Unlink toggle */}
            <button
              onClick={() => update({ linked: !linked })}
              aria-label={linked ? "Unlink dimensions" : "Link dimensions"}
              className={`mb-1 p-2 rounded-lg transition-colors cursor-pointer ${
                linked
                  ? "bg-orange-500/10 text-orange-500"
                  : "bg-gray-100 dark:bg-white/10 text-gray-400 hover:text-orange-500"
              }`}
            >
              {linked ? (
                <Link2 className="w-4 h-4" />
              ) : (
                <Unlink2 className="w-4 h-4" />
              )}
            </button>

            <NumberSlider label="Height" min={1} max={128} value={height} onChange={v => resize("height", v)} />
          </div>

          {/* Mode toggle */}
          <div>
            <span className="block text-sm font-bold text-gray-600 dark:text-gray-400 mb-1.5">
              Mode
            </span>
            <div className="flex gap-1">
              {MODES.map((m) => (
                <button
                  key={m}
                  onClick={() => {
                    update({ mode: m });
                    trackTool("circle-generator", "change-mode");
                  }}
                  className={`flex-1 py-1.5 px-3 rounded-lg text-sm font-bold cursor-pointer transition-colors capitalize ${
                    mode === m
                      ? "bg-orange-500 text-white"
                      : "bg-gray-100 dark:bg-white/10 text-gray-600 dark:text-gray-400 hover:bg-gray-200 dark:hover:bg-white/20"
                  }`}
                >
                  {m}
                </button>
              ))}
            </div>
          </div>
        </SettingsPanel>

        {/* Preview */}
        <Squircle
          cornerRadius={32}
          className="p-6 bg-paper-2 shadow-sm animate-in"
          style={{ animationDelay: "0.15s" }}
        >
          <div className="flex items-center justify-between mb-4">
            <span className="text-sm font-bold text-gray-700 dark:text-gray-300">
              Preview
            </span>
            <span className="text-sm font-bold text-gray-500 dark:text-gray-400">
              {blockCount} blocks ({Math.floor(blockCount / 64)}s{" "}
              {blockCount % 64}e) &middot; {width}&times;{height}
            </span>
          </div>

          <div className="-mx-6 -mb-6">
            <canvas
              ref={canvasRef}
              className="w-full rounded-b-[32px] pixelated"
            />
          </div>
        </Squircle>
      </div>
    </div>
  );
}
