"use client";

import { isRecord, useToolSettings } from "./Calculator";
import ResetConfirmation from "./ResetConfirmation";
import { useState, useMemo, useEffect, useCallback, useRef, useDeferredValue, useTransition, memo } from "react";
import { motion, useReducedMotion } from "framer-motion";
import SwatchColorPicker from "./SwatchColorPicker";
import Squircle from "@/components/Squircle";
import { hexToRgb, srgbToOklab } from "@/lib/colors";
import { RotateCcw, ArrowLeftRight, ChevronDown, Check, Shuffle, Link2, Maximize2, Minimize2 } from "lucide-react";
import blocks from "@/data/blocks.json";
import blockTextureContrast from "@/data/blockTextureContrast.json";
import { generateGradientOptions, selectGradientBlocks, MAX_PALETTE_OPTIONS } from "@/lib/blockGradient";
import { createBlockGradientShareAction } from "@/app/tools/block-gradient/actions";
import type { BlockGradientShareState, SharedGradientEndpoint as GradientEndpoint } from "@/lib/blockGradientShare";
import { trackUmamiEvent } from "@/lib/umami";
import { BLOCK_GRADIENT_STORAGE_KEY as STORAGE_KEY, BLOCK_GRADIENT_LAYOUT_KEY } from "@/lib/blockGradientLayout";
import {
  BLOCK_GRADIENT_PRESETS,
  isBlockAllowedForPresets,
  isBlockGradientPresetId,
  type BlockGradientPresetId,
} from "@/lib/blockGradientPresets";

const TEXTURE_BASE = "/textures/blocks";

const BLOCKS_BY_ID = new Map(blocks.map((block) => [block.id, block]));
const START: GradientEndpoint = { mode: "block", color: "#E79B33", blockId: "honeycomb_block" };
const END: GradientEndpoint = { mode: "block", color: "#611C24", blockId: "crimson_stem" };

type BlockWithLab = (typeof blocks)[number] & {
  lab: [number, number, number];
  textureContrast: number;
};

const DEFAULTS: BlockGradientShareState = {
  start: START, end: END, steps: 12, randomness: 20, gradientLength: 7, paletteOption: 0,
  blockPresets: [], excludedIds: [],
};

function endpoint(value: unknown, fallback: GradientEndpoint, presets: BlockGradientPresetId[]): GradientEndpoint {
  if (!isRecord(value) || (value.mode !== "color" && value.mode !== "block") ||
      typeof value.color !== "string" || !/^#[0-9a-f]{6}$/i.test(value.color)) return fallback;
  const block = typeof value.blockId === "string" && BLOCKS_BY_ID.get(value.blockId);
  return block && isBlockAllowedForPresets(block, presets)
    ? { mode: value.mode, color: value.color, blockId: block.id }
    : { mode: "color", color: value.color, blockId: null };
}

function restore(saved: Record<string, unknown>): BlockGradientShareState {
  // Older saves used a single preset. "all" is represented by the empty list.
  const presets = Array.isArray(saved.blockPresets) ? saved.blockPresets : [saved.blockPreset];
  const blockPresets = presets.filter((id: unknown): id is BlockGradientPresetId =>
    isBlockGradientPresetId(id) && id !== "all");
  const start = endpoint(saved.start ?? START, START, blockPresets);
  const end = endpoint(saved.end ?? END, END, blockPresets);
  const excluded = Array.isArray(saved.excludedIds) ? new Set<unknown>(saved.excludedIds) : [];
  const excludedIds = [...excluded].filter((id): id is string =>
    typeof id === "string" && BLOCKS_BY_ID.has(id) && id !== start.blockId && id !== end.blockId);
  function setting(key: "steps" | "randomness" | "gradientLength" | "paletteOption", min: number, max: number) {
    const value = saved[key];
    return typeof value === "number" && Number.isInteger(value) && value >= min && value <= max
      ? value : DEFAULTS[key];
  }
  return {
    start, end,
    steps: setting("steps", 3, 22),
    randomness: setting("randomness", 0, 100),
    gradientLength: setting("gradientLength", 3, 30),
    paletteOption: setting("paletteOption", 0, MAX_PALETTE_OPTIONS - 1),
    blockPresets, excludedIds,
  };
}

// Hash function for 2D noise grid points
function hash2d(x: number, y: number, seed: number): number {
  const h = Math.sin(x * 127.1 + y * 311.7 + seed * 9301) * 43758.5453;
  return h - Math.floor(h);
}

// 2D value noise — produces organic, spatially-correlated perturbation
function valueNoise2d(x: number, y: number, seed: number): number {
  const ix = Math.floor(x);
  const iy = Math.floor(y);
  const fx = x - ix;
  const fy = y - iy;

  // Smoothstep for natural interpolation
  const sx = fx * fx * (3 - 2 * fx);
  const sy = fy * fy * (3 - 2 * fy);

  // Random values at 4 corners
  const n00 = hash2d(ix, iy, seed);
  const n10 = hash2d(ix + 1, iy, seed);
  const n01 = hash2d(ix, iy + 1, seed);
  const n11 = hash2d(ix + 1, iy + 1, seed);

  // Bilinear interpolation
  const nx0 = n00 + (n10 - n00) * sx;
  const nx1 = n01 + (n11 - n01) * sx;
  return nx0 + (nx1 - nx0) * sy;
}

// Memoised so slider drags only re-render the wall cells whose block
// actually changed, rather than every image per input event.
const WallCell = memo(function WallCell({
  block,
  cellKey,
  onCellClick,
}: {
  block: BlockWithLab;
  cellKey: string;
  onCellClick: (block: BlockWithLab, cellKey: string, target: HTMLElement) => void;
}) {
  return (
    <img
      src={`${TEXTURE_BASE}/${block.texture}.png`}
      alt=""
      className="h-full w-full cursor-pointer object-cover hover:brightness-125 transition-[filter] block-texture"
      style={{ aspectRatio: "1" }}
      onClick={(e) => {
        e.stopPropagation();
        onCellClick(block, cellKey, e.currentTarget);
      }}
    />
  );
});

export default function BlockGradient({
  initialState = null,
  initialShareId = null,
}: {
  initialState?: BlockGradientShareState | null;
  initialShareId?: string | null;
}) {
  const [recipe, update, resetAll, hydrated] = useToolSettings(STORAGE_KEY, DEFAULTS, restore, initialState);
  const { start, end, steps, randomness, gradientLength, paletteOption, blockPresets, excludedIds } = recipe;
  const [copied, setCopied] = useState(false);
  const [shareStatus, setShareStatus] = useState<"idle" | "copied" | "error">("idle");
  const [shared, setShared] = useState(() =>
    initialState && initialShareId ? { id: initialShareId, key: JSON.stringify(initialState) } : null,
  );
  const [isSharing, startSharing] = useTransition();
  const [showResetConfirm, setShowResetConfirm] = useState(false);
  const [presetMenuOpen, setPresetMenuOpen] = useState(false);
  const [isPreviewExpanded, setIsPreviewExpanded] = useState(false);
  const [previewWallBounds, setPreviewWallBounds] = useState({
    width: 0,
    height: 0,
  });
  const [previewTopOffset, setPreviewTopOffset] = useState(112);
  const prefersReducedMotion = useReducedMotion();

  // Deferred slider values: the slider thumb and its label update
  // immediately, while the gradient/wall recomputes render at low
  // priority so drags stay responsive on slower devices.
  const deferredSteps = useDeferredValue(steps);
  const deferredRandomness = useDeferredValue(randomness);
  const deferredGradientLength = useDeferredValue(gradientLength);

  // Block picker modal state
  const [blockPickerFor, setBlockPickerFor] = useState<
    "start" | "end" | null
  >(null);
  const [blockSearch, setBlockSearch] = useState("");
  const [tooltip, setTooltip] = useState<{
    name: string;
    texture?: string;
    subtitle?: string;
    x: number;
    y: number;
  } | null>(null);

  // Wall block info popover
  const [wallPopover, setWallPopover] = useState<{
    block: BlockWithLab;
    x: number;
    y: number;
    cellKey: string;
  } | null>(null);

  const presetMenuRef = useRef<HTMLDivElement>(null);
  const previewRef = useRef<HTMLDivElement>(null);
  const previewWallAreaRef = useRef<HTMLDivElement>(null);
  const toolRef = useRef<HTMLDivElement>(null);
  const canCacheLayoutRef = useRef(false);
  canCacheLayoutRef.current = !isPreviewExpanded && steps === deferredSteps &&
    gradientLength === deferredGradientLength;

  useEffect(() => {
    const tool = toolRef.current;
    if (!hydrated || !tool) return;
    let cached: object | null = null;
    const measure = () => {
      cached = null;
      if (!canCacheLayoutRef.current) return;
      try {
        cached = {
          width: window.innerWidth,
          viewportHeight: window.innerHeight,
          route: window.location.pathname + window.location.search,
          settings: localStorage.getItem(STORAGE_KEY),
          height: tool.getBoundingClientRect().height,
        };
      } catch { /* Storage may be unavailable. */ }
    };
    const persist = () => {
      if (!cached || !canCacheLayoutRef.current) return;
      try { sessionStorage.setItem(BLOCK_GRADIENT_LAYOUT_KEY, JSON.stringify(cached)); }
      catch { /* A missing height cache must not interrupt the tool. */ }
    };
    const onPageHide = () => { measure(); persist(); };
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(tool);
    window.addEventListener("pagehide", onPageHide);
    return () => {
      persist();
      observer.disconnect();
      window.removeEventListener("pagehide", onPageHide);
    };
  }, [hydrated]);

  useEffect(() => {
    if (hydrated && steps === deferredSteps && gradientLength === deferredGradientLength) {
      document.documentElement.style.removeProperty("--block-gradient-loading-height");
    }
  }, [hydrated, steps, deferredSteps, gradientLength, deferredGradientLength]);

  // Close wall popover on outside click
  useEffect(() => {
    if (!wallPopover) return;
    const handler = () => setWallPopover(null);
    document.addEventListener("click", handler);
    return () => document.removeEventListener("click", handler);
  }, [wallPopover]);

  // Close modals on Escape key
  useEffect(() => {
    const handler = (e: KeyboardEvent) => {
      if (e.key !== "Escape" || showResetConfirm) return;
      if (isPreviewExpanded) setIsPreviewExpanded(false);
      else if (presetMenuOpen) setPresetMenuOpen(false);
      else if (blockPickerFor) { setBlockPickerFor(null); setTooltip(null); }
      else if (wallPopover) setWallPopover(null);
    };
    document.addEventListener("keydown", handler);
    return () => document.removeEventListener("keydown", handler);
  }, [isPreviewExpanded, presetMenuOpen, showResetConfirm, blockPickerFor, wallPopover]);

  useEffect(() => {
    if (!presetMenuOpen) return;
    const handler = (e: MouseEvent) => {
      if (!presetMenuRef.current?.contains(e.target as Node)) {
        setPresetMenuOpen(false);
      }
    };
    document.addEventListener("mousedown", handler);
    return () => document.removeEventListener("mousedown", handler);
  }, [presetMenuOpen]);

  useEffect(() => {
    if (!hydrated || !previewWallAreaRef.current) return;

    const wallArea = previewWallAreaRef.current;
    const observer = new ResizeObserver(([entry]) => {
      setPreviewWallBounds({
        width: entry.contentRect.width,
        height: entry.contentRect.height,
      });
    });
    observer.observe(wallArea);
    return () => observer.disconnect();
  }, [hydrated, isPreviewExpanded]);

  // Pre-compute OkLAB values for all blocks
  const blocksWithLab = useMemo<BlockWithLab[]>(() => blocks.map((block) => ({
    ...block,
    lab: srgbToOklab(...hexToRgb(block.color)),
    textureContrast: blockTextureContrast[block.texture as keyof typeof blockTextureContrast],
  })), []);

  const selectedPresets = useMemo(
    () => BLOCK_GRADIENT_PRESETS.filter((preset) => blockPresets.includes(preset.id)),
    [blockPresets]
  );

  const fullPalettePreset =
    BLOCK_GRADIENT_PRESETS.find((preset) => preset.id === "all") ??
    BLOCK_GRADIENT_PRESETS[0];

  const presetLabel =
    selectedPresets.length === 0
      ? fullPalettePreset.name
      : selectedPresets.map((preset) => preset.name).join(" + ");

  const presetDescription =
    selectedPresets.length === 0
      ? fullPalettePreset.description
      : selectedPresets.length === 1
        ? selectedPresets[0].description
        : "Blocks must match every selected preset.";

  const presetBlocks = useMemo(() => {
    return blocksWithLab.filter((block) => isBlockAllowedForPresets(block, blockPresets));
  }, [blocksWithLab, blockPresets]);

  function setBlockPresets(presets: BlockGradientPresetId[]) {
    update({
      blockPresets: presets,
      start: endpoint(start, START, presets),
      end: endpoint(end, END, presets),
    });
  }

  // Available blocks for gradient matching (excluding preset-hidden, user-excluded + glazed terracotta)
  const availableBlocks = useMemo(() => {
    const excluded = new Set(excludedIds);
    return presetBlocks.filter(
      (b) => !excluded.has(b.id) && !b.id.endsWith("_glazed_terracotta")
    );
  }, [presetBlocks, excludedIds]);

  // Pre-compute start/end OkLAB values
  const startLab = useMemo(
    () => srgbToOklab(...hexToRgb(start.color)),
    [start.color]
  );
  const endLab = useMemo(
    () => srgbToOklab(...hexToRgb(end.color)),
    [end.color]
  );

  // Discover all five options in one matching pass per sample. Keep this
  // independent of the Blocks slider so dragging it never re-runs the search.
  const uniqueGradientOptions = useMemo(() => {
    const searchBlocks = availableBlocks.length > 0
      ? availableBlocks
      : presetBlocks.length > 0
        ? presetBlocks
        : blocksWithLab.slice(0, 1);
    const startBlock = start.blockId
      ? presetBlocks.find((b) => b.id === start.blockId)
      : undefined;
    const endBlock = end.blockId
      ? presetBlocks.find((b) => b.id === end.blockId)
      : undefined;
    return generateGradientOptions(startLab, endLab, searchBlocks, startBlock, endBlock);
  }, [startLab, endLab, availableBlocks, start.blockId, end.blockId, presetBlocks, blocksWithLab]);

  // Fit the requested number of blocks to the colour path, then discard any
  // options that become identical at the chosen display length.
  const displayGradientOptions = useMemo(() => {
    const options: BlockWithLab[][] = [];
    const signatures = new Set<string>();

    for (const unique of uniqueGradientOptions) {
      const result = selectGradientBlocks(unique, deferredSteps, startLab, endLab);

      const signature = result.map((block) => block.id).join("|");
      if (!signatures.has(signature)) {
        signatures.add(signature);
        options.push(result);
      }
    }

    return options;
  }, [uniqueGradientOptions, deferredSteps, startLab, endLab]);

  const activePaletteOption = paletteOption % displayGradientOptions.length;
  const displayGradient = displayGradientOptions[activePaletteOption] ?? [];
  const currentShareState = useMemo(() => ({ ...recipe, paletteOption: activePaletteOption }),
    [recipe, activePaletteOption]);
  const currentRecipeKey = useMemo(
    () => JSON.stringify(currentShareState),
    [currentShareState],
  );
  const visibleShareId = shared?.key === currentRecipeKey ? shared.id : null;

  useEffect(() => setShareStatus("idle"), [currentRecipeKey]);
  useEffect(() => {
    if (shareStatus !== "copied") return;
    const timer = setTimeout(() => setShareStatus("idle"), 1500);
    return () => clearTimeout(timer);
  }, [shareStatus]);

  // Build the wall grid with per-cell randomness
  const BASE_WALL_COLS = 10;
  const WALL_ROWS = deferredGradientLength;
  const fittedWallColumns = !isPreviewExpanded && previewWallBounds.height > 0
    ? Math.max(BASE_WALL_COLS, Math.ceil(previewWallBounds.width * WALL_ROWS / previewWallBounds.height))
    : BASE_WALL_COLS;
  // A nearly collapsed viewport must not create thousands of invisible tiles.
  const WALL_COLS = fittedWallColumns * WALL_ROWS <= 5_000 ? fittedWallColumns : BASE_WALL_COLS;
  const randFactor = deferredRandomness / 100;

  const wallGrid = useMemo(() => {
    const blocks = displayGradient;
    const len = blocks.length;
    const rows: BlockWithLab[][] = [];
    for (let r = 0; r < WALL_ROWS; r++) {
      const row: BlockWithLab[] = [];
      for (let c = 0; c < WALL_COLS; c++) {
        let t = WALL_ROWS === 1 ? 0 : r / (WALL_ROWS - 1);

        // Apply randomness: organic 2D noise perturbation
        if (randFactor > 0) {
          const noise = valueNoise2d(c * 0.4, r * 0.4, deferredSteps);
          const perturbation = (noise - 0.5) * randFactor;
          t = Math.max(0, Math.min(1, t + perturbation));
        }

        // Map t to a position in the display block list
        const idx = Math.round(t * (len - 1));
        row.push(blocks[idx]);
      }
      rows.push(row);
    }
    return rows;
  }, [
    displayGradient,
    randFactor,
    deferredSteps,
    WALL_ROWS,
    WALL_COLS,
  ]);

  const handleWallCellClick = useCallback(
    (block: BlockWithLab, cellKey: string, target: HTMLElement) => {
      setWallPopover((current) => {
        if (current?.cellKey === cellKey) return null;
        const rect = target.getBoundingClientRect();
        return {
          block,
          x: rect.left + rect.width / 2,
          y: rect.top - 4,
          cellKey,
        };
      });
    },
    []
  );

  const toggleExpandedPreview = () => {
    setWallPopover(null);
    const willExpand = !isPreviewExpanded;
    setIsPreviewExpanded(willExpand);
    if (willExpand) {
      const navbarBottom = document
        .querySelector<HTMLElement>("[data-site-navbar]")
        ?.getBoundingClientRect().bottom ?? 0;
      const topOffset = Math.ceil(navbarBottom + 16);
      setPreviewTopOffset(topOffset);

      requestAnimationFrame(() => {
        const preview = previewRef.current;
        if (!preview) return;
        window.scrollTo({
          behavior: "smooth",
          top: Math.max(
            0,
            preview.getBoundingClientRect().top + window.scrollY - topOffset,
          ),
        });
      });
    }
  };

  // Expanded previews may fit more tiles in landscape. Keep each tile's
  // original coordinates as its key when transposing the grid.
  const fit = (cols: number, rows: number) =>
    Math.min(previewWallBounds.width / cols, previewWallBounds.height / rows);
  const rotate = isPreviewExpanded && fit(WALL_ROWS, WALL_COLS) > fit(WALL_COLS, WALL_ROWS);
  const columns = rotate ? WALL_ROWS : WALL_COLS;
  const rows = rotate ? WALL_COLS : WALL_ROWS;
  const cellSize = fit(columns, rows);
  const wallCells = useMemo(() => {
    const cells = [];
    for (let r = 0; r < rows; r++) {
      for (let c = 0; c < columns; c++) {
        const y = rotate ? c : r;
        const x = rotate ? r : c;
        const key = `${y}-${x}`;
        cells.push(<WallCell key={key} block={wallGrid[y][x]} cellKey={key} onCellClick={handleWallCellClick} />);
      }
    }
    return cells;
  }, [wallGrid, columns, rows, rotate, handleWallCellClick]);

  // Filtered blocks for modal
  const filteredBlocks = useMemo(() => {
    if (!blockSearch.trim()) return presetBlocks;
    const q = blockSearch.toLowerCase();
    return presetBlocks.filter((b) => b.name.toLowerCase().includes(q));
  }, [blockSearch, presetBlocks]);

  const openBlockPicker = (endpoint: "start" | "end") => {
    setBlockSearch("");
    setBlockPickerFor(endpoint);
  };

  const selectBlock = (block: (typeof blocks)[number]) => {
    if (!blockPickerFor) return;
    const selection: GradientEndpoint = { mode: "block", color: block.color, blockId: block.id };
    update({ [blockPickerFor]: selection });
    setBlockPickerFor(null);
    setTooltip(null);
  };

  const excludeBlock = (blockId: string) => {
    if (blockId === start.blockId || blockId === end.blockId) return;
    if (!excludedIds.includes(blockId)) {
      update({ excludedIds: [...excludedIds, blockId] });
    }
    setWallPopover(null);
  };

  const unexcludeBlock = (blockId: string) => {
    update({ excludedIds: excludedIds.filter(id => id !== blockId) });
  };

  const copyBlockList = () => {
    const names = displayGradient.map((b) => b.name).join(", ");
    navigator.clipboard.writeText(names);
    setCopied(true);
    setTimeout(() => setCopied(false), 1500);
  };

  const copyShareLink = () => {
    setShareStatus("idle");
    startSharing(async () => {
      try {
        const result = visibleShareId
          ? { success: true, id: visibleShareId } as const
          : await createBlockGradientShareAction(currentShareState);
        if (!result.success) {
          setShareStatus("error");
          return;
        }

        const url = new URL("/tools/block-gradient", window.location.origin);
        url.searchParams.set("share", result.id);
        await navigator.clipboard.writeText(url.href);
        trackUmamiEvent("tool-share-link-copied", {
          tool: "block-gradient",
          result: visibleShareId ? "existing-link" : "new-link",
        });
        setShared({ id: result.id, key: currentRecipeKey });
        setShareStatus("copied");
      } catch {
        setShareStatus("error");
      }
    });
  };

  const tryAnotherPalette = () => {
    update({ paletteOption: (activePaletteOption + 1) % displayGradientOptions.length });
    setWallPopover(null);
  };

  const selectedBlockId =
    blockPickerFor === "start" ? start.blockId : end.blockId;
  const compactShareId = visibleShareId && visibleShareId.length > 12
    ? `${visibleShareId.slice(0, 11)}…`
    : visibleShareId;

  function renderEndpoint(side: "start" | "end") {
    const endpoint = recipe[side];
    const setEndpoint = (value: GradientEndpoint) => update({ [side]: value });
    const label = side === "start" ? "Start" : "End";
    const block = endpoint.blockId ? BLOCKS_BY_ID.get(endpoint.blockId) : null;

    return (
      <Squircle
        cornerRadius={32}
        className="p-6 bg-paper-2 shadow-sm animate-in"
        style={{ animationDelay: side === "start" ? "0.1s" : "0.15s" }}
      >
        <label className="block text-sm font-bold text-gray-700 dark:text-gray-300 mb-3">
          {label} {endpoint.mode === "block" ? "Block" : "Colour"}
        </label>
        <div className="flex gap-1 mb-4">
          {(["color", "block"] as const).map((mode) => (
            <button
              key={mode}
              onClick={() => setEndpoint({ ...endpoint, mode })}
              className={`flex-1 py-1.5 px-3 rounded-lg text-sm font-bold cursor-pointer transition-colors ${
                endpoint.mode === mode
                  ? "bg-orange-500 text-white"
                  : "bg-gray-100 dark:bg-white/10 text-gray-600 dark:text-gray-400 hover:bg-gray-200 dark:hover:bg-white/20"
              }`}
            >
              {mode === "color" ? "Colour" : "Block"}
            </button>
          ))}
        </div>
        {endpoint.mode === "color" ? (
          <SwatchColorPicker
            color={endpoint.color}
            ariaLabel={`${label} colour`}
            triggerClassName="w-full flex items-center gap-3 py-2.5 px-3 rounded-xl border-2 border-dashed border-line hover:border-orange-400 transition-colors cursor-pointer"
            onChange={(color) => setEndpoint({ mode: "color", color, blockId: null })}
          >
            <div className="w-8 h-8 flex-shrink-0 rounded border border-black/10 dark:border-white/15" style={{ backgroundColor: endpoint.color }} />
            <span className="text-sm font-bold text-gray-700 dark:text-gray-200">
              {endpoint.color.toUpperCase()}
            </span>
          </SwatchColorPicker>
        ) : (
          <button
            onClick={() => openBlockPicker(side)}
            className="w-full flex items-center gap-3 py-2.5 px-3 rounded-xl border-2 border-dashed border-line hover:border-orange-400 text-gray-500 hover:text-orange-500 transition-colors cursor-pointer"
          >
            {block && (
              <div key={block.texture} className="w-8 h-8 flex-shrink-0 rounded overflow-hidden">
                <img src={`${TEXTURE_BASE}/${block.texture}.png`} alt={block.name} className="w-full h-full block-texture" />
              </div>
            )}
            <span className="text-sm font-bold text-gray-700 dark:text-gray-200">
              {block?.name || "Pick Block"}
            </span>
          </button>
        )}
      </Squircle>
    );
  }

  if (!hydrated) {
    return <div className="min-h-screen" style={{ minHeight: "var(--block-gradient-loading-height, 100vh)" }} />;
  }

  return (
    <div ref={toolRef} style={{ minHeight: "var(--block-gradient-loading-height, 0px)" }}>
      <div className="container mx-auto px-4 max-w-6xl">
        {/* Endpoint pickers */}
        <div className="grid grid-cols-1 md:grid-cols-[1fr_auto_1fr] gap-4 md:gap-6 mb-6 items-center">
          {renderEndpoint("start")}

          {/* Swap button */}
          <button
            onClick={() => update({ start: end, end: start })}
            aria-label="Swap start and end"
            className="hidden md:flex w-10 h-10 items-center justify-center rounded-full bg-gray-100 dark:bg-white/10 text-gray-400 hover:text-orange-500 hover:bg-orange-500/10 transition-colors cursor-pointer animate-in"
            style={{ animationDelay: "0.125s" }}
          >
            <ArrowLeftRight className="w-4 h-4" />
          </button>

          {renderEndpoint("end")}
        </div>

        {/* Steps & settings */}
        {/* Result section */}
        <Squircle
          cornerRadius={32}
          className="p-6 bg-paper-2 shadow-sm animate-in"
          style={{ animationDelay: "0.2s" }}
        >
          <div className="flex items-center justify-between mb-3">
            <label className="text-sm font-bold text-gray-700 dark:text-gray-300">
              Settings
            </label>
            <button
              onClick={() => setShowResetConfirm(true)}
              aria-label="Reset all settings"
              className="flex items-center gap-1.5 text-xs font-bold text-gray-400 hover:text-orange-500 transition-colors cursor-pointer"
            >
              <RotateCcw className="w-3.5 h-3.5" />
              Reset
            </button>
          </div>

          {/* Preset filter */}
          <div className="mb-4">
            <div ref={presetMenuRef} className="relative">
              <label className="block text-xs font-bold text-gray-500 dark:text-gray-400 mb-1">
                Preset
              </label>
              <button
                type="button"
                onClick={() => setPresetMenuOpen((open) => !open)}
                aria-haspopup="listbox"
                aria-expanded={presetMenuOpen}
                className="w-full flex items-center justify-between gap-2 px-3 py-2.5 rounded-xl border border-line bg-paper text-sm font-bold text-gray-700 dark:text-gray-200 hover:bg-paper/80 focus:outline-none focus:border-orange-400 transition-colors cursor-pointer"
              >
                <span className="truncate">{presetLabel}</span>
                <ChevronDown
                  className={`w-4 h-4 text-gray-400 transition-transform ${
                    presetMenuOpen ? "rotate-180" : ""
                  }`}
                />
              </button>
              {presetMenuOpen && (
                <div
                  role="listbox"
                  aria-multiselectable
                  className="absolute left-0 right-0 top-full mt-2 z-30 bg-paper-2 rounded-xl shadow-lg overflow-hidden animate-[scaleIn_0.15s_ease-out]"
                >
                  {BLOCK_GRADIENT_PRESETS.map((preset) => {
                    const isFullPalette = preset.id === "all";
                    const selected = isFullPalette
                      ? blockPresets.length === 0
                      : blockPresets.includes(preset.id);
                    return (
                      <button
                        key={preset.id}
                        type="button"
                        role="option"
                        aria-selected={selected}
                        onClick={() => {
                          if (isFullPalette) {
                            setBlockPresets([]);
                            setPresetMenuOpen(false);
                          } else {
                            setBlockPresets(selected
                              ? blockPresets.filter(id => id !== preset.id)
                              : [...blockPresets, preset.id]);
                          }
                        }}
                        className={`w-full flex items-center justify-between gap-3 px-3 py-2.5 text-left text-sm font-bold transition-colors cursor-pointer ${
                          selected
                            ? "bg-orange-500/10 text-orange-500"
                            : "text-gray-700 dark:text-gray-300 hover:bg-paper"
                        }`}
                      >
                        <span>{preset.name}</span>
                        {selected && <Check className="w-4 h-4" />}
                      </button>
                    );
                  })}
                </div>
              )}
            </div>
            <p className="mt-1.5 text-xs text-gray-400 dark:text-gray-500">
              {presetDescription} Matching from {availableBlocks.length} blocks.
            </p>
          </div>

          {/* Excluded blocks */}
          {excludedIds.length > 0 && (
            <div className="mb-4">
              <p className="text-xs font-bold text-gray-500 dark:text-gray-400 mb-2">
                Excluded ({excludedIds.length})
              </p>
              <div className="flex flex-wrap gap-1.5">
                {excludedIds.map((id) => {
                  const block = BLOCKS_BY_ID.get(id);
                  if (!block) return null;
                  return (
                    <button
                      key={id}
                      onClick={() => unexcludeBlock(id)}
                      className="inline-flex items-center gap-1.5 px-2 py-1 rounded-lg bg-red-500/10 text-[11px] font-medium text-red-500 hover:bg-red-500/20 transition-colors cursor-pointer"
                    >
                      <div className="w-3.5 h-3.5 flex-shrink-0 overflow-hidden">
                        <img
                          src={`${TEXTURE_BASE}/${block.texture}.png`}
                          alt=""
                          className="w-full h-full block-texture"
                        />
                      </div>
                      {block.name}
                      <span className="text-[10px] opacity-70">✕</span>
                    </button>
                  );
                })}
              </div>
            </div>
          )}

          {/* Blocks slider */}
          <div className="mb-4 pt-4 border-t border-line">
            <label className="block text-xs font-bold text-gray-500 dark:text-gray-400 mb-1">
              Blocks: {steps}
            </label>
            <input
              type="range"
              min={3}
              max={22}
              value={steps}
              onChange={(e) => update({ steps: Number(e.target.value) })}
              className="w-full cursor-pointer"
            />
          </div>

          {/* Block list */}
          <div className="mb-2 flex items-center justify-between gap-3">
            <p className="text-xs font-bold text-gray-500 dark:text-gray-400">Block List ({displayGradient.length})</p>
            <button
              type="button"
              onClick={copyShareLink}
              disabled={isSharing}
              aria-label={visibleShareId ? `Copy share link ${visibleShareId}` : "Create share link"}
              title={visibleShareId ? `Share ID: ${visibleShareId}` : "Create share link"}
              className="inline-flex min-w-0 cursor-pointer items-center gap-1.5 rounded-lg px-2 py-1 text-xs font-bold text-orange-500 transition-colors hover:bg-orange-500/10 disabled:cursor-wait disabled:opacity-60"
            >
              {shareStatus === "copied"
                ? <Check className="h-3.5 w-3.5 shrink-0" />
                : <Link2 className="h-3.5 w-3.5 shrink-0" />}
              {isSharing
                ? "Sharing..."
                : shareStatus === "error"
                    ? "Try Again"
                    : compactShareId
                      ? compactShareId
                      : "Share"}
            </button>
          </div>
          <div className="grid gap-1.5" style={{ gridTemplateColumns: "repeat(auto-fill, minmax(80px, 1fr))" }}>
            {displayGradient.map((block, i) => (
              <button
                key={`${block.id}-${i}`}
                onClick={(e) => {
                  e.stopPropagation();
                  setTooltip(null);
                  handleWallCellClick(block, `list-${i}`, e.currentTarget);
                }}
                onMouseEnter={(e) => {
                  const rect = e.currentTarget.getBoundingClientRect();
                  setTooltip({
                    name: block.name,
                    texture: block.texture,
                    x: rect.left + rect.width / 2,
                    y: rect.top - 4,
                  });
                }}
                onMouseLeave={() => setTooltip(null)}
                className="rounded-lg overflow-hidden cursor-pointer transition-all hover:brightness-125 hover:scale-110 hover:z-10 aspect-square"
              >
                <img
                  src={`${TEXTURE_BASE}/${block.texture}.png`}
                  alt={block.name}
                  className="w-full h-full block-texture"
                />
              </button>
            ))}
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-2 mt-4">
            <button
              onClick={tryAnotherPalette}
              disabled={displayGradientOptions.length <= 1}
              aria-label={`Try another palette. Option ${activePaletteOption + 1} of ${displayGradientOptions.length}`}
              className="flex items-center justify-center gap-2 bg-paper hover:bg-line disabled:opacity-50 disabled:cursor-not-allowed text-gray-700 dark:text-gray-200 font-bold py-3 px-4 rounded-xl transition-colors cursor-pointer active:scale-95"
            >
              <Shuffle className="w-4 h-4" />
              Refresh Palette
            </button>
            <button
              onClick={copyBlockList}
              data-umami-event="tool-result-copied"
              data-umami-event-tool="block-gradient"
              data-umami-event-result="block-list"
              className="bg-orange-500 hover:bg-orange-600 text-white font-bold py-3 px-4 rounded-xl transition-colors cursor-pointer active:scale-95"
            >
              {copied ? "Copied!" : "Copy Block List"}
            </button>
          </div>

        </Squircle>

        {/* Preview */}
        <motion.div
          ref={previewRef}
          layout
          transition={{
            layout: prefersReducedMotion
              ? { duration: 0 }
              : {
                  duration: 0.5,
                  ease: [0.4, 0, 0.2, 1],
                },
          }}
          className={isPreviewExpanded
            ? "relative mt-4 w-[calc(100vw-2rem)] scroll-m-4"
            : ""}
          style={isPreviewExpanded
            ? { marginLeft: "calc(50% - 50vw + 1rem)" }
            : undefined}
        >
          <Squircle
            cornerRadius={32}
            className={`${
              isPreviewExpanded
                ? ""
                : "mt-6"
            } flex flex-col bg-paper-2 shadow-sm animate-in overflow-hidden`}
            style={{
              animationDelay: "0.25s",
              maxHeight: `calc(100dvh - ${previewTopOffset + 16}px)`,
              height: isPreviewExpanded
                ? `calc(100dvh - ${previewTopOffset + 16}px)`
                : undefined,
            }}
          >
            <div className={`flex shrink-0 items-start justify-between gap-4 px-6 pb-3 ${
              isPreviewExpanded ? "pt-4" : "pt-6"
            }`}>
              <div>
                <label className="block text-sm font-bold text-gray-700 dark:text-gray-300">
                  Preview
                </label>
                <p className="text-xs text-gray-400 dark:text-gray-500 mt-1">
                  Click a block to add it to your exclusion list
                </p>
              </div>
              <button
                type="button"
                onClick={toggleExpandedPreview}
                aria-label={isPreviewExpanded ? "Restore preview size" : "Fit preview to screen"}
                title={isPreviewExpanded ? "Restore preview size" : "Fit preview to screen"}
                className="flex h-9 shrink-0 cursor-pointer items-center justify-center gap-2 rounded-xl border border-orange-500/20 bg-orange-500/10 px-3 text-xs font-bold text-orange-600 transition-[background-color,border-color,color,transform] hover:border-orange-500 hover:bg-orange-500 hover:text-white active:scale-95 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-orange-500 focus-visible:ring-offset-2 focus-visible:ring-offset-paper-2 dark:text-orange-400 dark:hover:text-white"
              >
                {isPreviewExpanded ? (
                  <Minimize2 className="h-4 w-4" aria-hidden="true" />
                ) : (
                  <Maximize2 className="h-4 w-4" aria-hidden="true" />
                )}
                <span>{isPreviewExpanded ? "Restore" : "Fit to screen"}</span>
              </button>
            </div>
            <div
              ref={previewWallAreaRef}
              className={isPreviewExpanded
                ? "flex min-h-0 flex-1 items-center justify-center overflow-hidden p-4"
                : "relative min-h-0 w-full shrink"}
              style={isPreviewExpanded ? undefined : { aspectRatio: `${BASE_WALL_COLS} / ${WALL_ROWS}` }}
            >
              <div className={isPreviewExpanded ? "contents" : "absolute inset-0 flex items-center justify-center"}>
                <div
                  className="grid overflow-hidden"
                  style={{
                    width: cellSize * columns,
                    height: cellSize * rows,
                    gridTemplateColumns: `repeat(${columns}, minmax(0, 1fr))`,
                    gridTemplateRows: `repeat(${rows}, minmax(0, 1fr))`,
                  }}
                >
                  {wallCells}
                </div>
              </div>
            </div>
            <div className={`${
              isPreviewExpanded
                ? "grid grid-cols-2 gap-6 py-3"
                : "flex flex-col gap-4 py-4"
            } shrink-0 border-t border-line px-6`}>
              {/* Randomness slider */}
              <div>
                <label className="block text-xs font-bold text-gray-500 dark:text-gray-400 mb-1">
                  Randomness: {randomness}%
                </label>
                <input
                  type="range"
                  min={0}
                  max={100}
                  value={randomness}
                  onChange={(e) => update({ randomness: Number(e.target.value) })}
                  className="w-full cursor-pointer"
                />
              </div>
              {/* Gradient length slider */}
              <div>
                <label className="block text-xs font-bold text-gray-500 dark:text-gray-400 mb-1">
                  Gradient Length: {gradientLength} blocks
                </label>
                <input
                  type="range"
                  min={3}
                  max={30}
                  value={gradientLength}
                  onChange={(e) => update({ gradientLength: Number(e.target.value) })}
                  className="w-full cursor-pointer"
                />
              </div>
            </div>
          </Squircle>

          {/* Keep the block popover with the preview panel. */}
          {wallPopover && (
            <div
              className="fixed z-[60] -translate-x-1/2 -translate-y-full animate-[scaleIn_0.1s_ease-out]"
              style={{ left: wallPopover.x, top: wallPopover.y }}
            >
              <div className="bg-paper-2 rounded-xl shadow-xl border border-line p-3 flex items-center gap-3">
                <div className="w-8 h-8 flex-shrink-0 rounded overflow-hidden">
                  <img
                    src={`${TEXTURE_BASE}/${wallPopover.block.texture}.png`}
                    alt=""
                    className="w-full h-full block-texture"
                  />
                </div>
                <div>
                  <p className="text-sm font-bold text-gray-800 dark:text-gray-200">
                    {wallPopover.block.name}
                  </p>
                  {wallPopover.block.id !== start.blockId && wallPopover.block.id !== end.blockId && (
                    <button
                      onClick={(e) => {
                        e.stopPropagation();
                        excludeBlock(wallPopover.block.id);
                      }}
                      className="text-[11px] text-red-500 hover:text-red-600 font-bold cursor-pointer mt-0.5"
                    >
                      Exclude
                    </button>
                  )}
                </div>
              </div>
              <div className="flex justify-center">
                <div className="w-2 h-2 bg-paper-2 border-b border-r border-line rotate-45 -mt-1.5" />
              </div>
            </div>
          )}
        </motion.div>
      </div>

      {/* Block Picker Modal */}
      {blockPickerFor && (
        <div
          className="fixed inset-0 bg-black/50 backdrop-blur-sm z-50 flex items-center justify-center p-4 animate-[fadeIn_0.15s_ease-out]"
          onClick={() => {
            setBlockPickerFor(null);
            setTooltip(null);
          }}
        >
          <div
            className="bg-paper-2 rounded-2xl p-6 max-w-2xl w-full shadow-2xl animate-[scaleIn_0.2s_ease-out] flex flex-col"
            style={{ maxHeight: "80vh" }}
            onClick={(e) => e.stopPropagation()}
          >
            <div className="flex items-center justify-between mb-4">
              <div>
                <h2 className="text-lg font-bold text-gray-800 dark:text-gray-100">
                  Pick a Block
                </h2>
                <p className="text-xs text-gray-400 dark:text-gray-500">
                  {presetLabel} preset
                </p>
              </div>
              <button
                onClick={() => {
                  setBlockPickerFor(null);
                  setTooltip(null);
                }}
                aria-label="Close"
                className="w-8 h-8 rounded-lg bg-gray-100 dark:bg-white/10 hover:bg-gray-200 dark:hover:bg-white/20 flex items-center justify-center text-gray-500 cursor-pointer transition-colors"
              >
                ✕
              </button>
            </div>
            <input
              type="search"
              aria-label="Search blocks"
              placeholder="Search blocks..."
              value={blockSearch}
              onChange={(e) => setBlockSearch(e.target.value)}
              autoFocus
              className="w-full px-4 py-2.5 rounded-xl border border-line bg-paper text-sm focus:outline-none focus:border-orange-400 mb-4"
            />
            <div
              className="overflow-y-auto flex-1 -ml-1 pl-1 pr-2 themed-scrollbar"
              onMouseLeave={() => setTooltip(null)}
            >
              <div className="grid grid-cols-6 sm:grid-cols-8 gap-2 p-1">
                {filteredBlocks.map((block) => (
                  <button
                    key={block.id}
                    onClick={() => selectBlock(block)}
                    onMouseEnter={(e) => {
                      const rect = e.currentTarget.getBoundingClientRect();
                      setTooltip({
                        name: block.name,
                        x: rect.left + rect.width / 2,
                        y: rect.top - 4,
                      });
                    }}
                    onMouseLeave={() => setTooltip(null)}
                    className={`rounded-lg overflow-hidden cursor-pointer transition-transform hover:scale-110 hover:z-10 ${
                      selectedBlockId === block.id
                        ? "ring-2 ring-orange-500 ring-offset-1 ring-offset-paper-2"
                        : ""
                    }`}
                    style={{ backgroundColor: block.color }}
                  >
                    <img
                      src={`${TEXTURE_BASE}/${block.texture}.png`}
                      alt={block.name}
                      width={40}
                      height={40}
                      className="w-full aspect-square block-texture"
                    />
                  </button>
                ))}
              </div>
              {filteredBlocks.length === 0 && (
                <p className="text-sm text-gray-400 text-center py-8">
                  No blocks found for &ldquo;{blockSearch}&rdquo;
                </p>
              )}
            </div>
          </div>
        </div>
      )}

      {/* Fixed tooltip for block picker */}
      {tooltip && (
        <div
          className="fixed z-[60] pointer-events-none -translate-x-1/2 -translate-y-full whitespace-nowrap animate-[fadeIn_0.1s_ease-out]"
          style={{ left: tooltip.x, top: tooltip.y }}
        >
          <div className="bg-paper-2 rounded-xl shadow-xl border border-line p-3 flex items-center gap-3">
            {tooltip.texture && (
              <div className="w-8 h-8 flex-shrink-0 rounded overflow-hidden">
                <img
                  src={`${TEXTURE_BASE}/${tooltip.texture}.png`}
                  alt=""
                  className="w-full h-full block-texture"
                />
              </div>
            )}
            <div>
              <p className="text-sm font-bold text-gray-800 dark:text-gray-200">
                {tooltip.name}
              </p>
              {tooltip.subtitle && (
                <p className="text-[11px] text-gray-400 font-bold mt-0.5">
                  {tooltip.subtitle}
                </p>
              )}
            </div>
          </div>
          <div className="flex justify-center">
            <div className="w-2 h-2 bg-paper-2 border-b border-r border-line rotate-45 -mt-1.5" />
          </div>
        </div>
      )}

      {showResetConfirm && (
        <ResetConfirmation onClose={() => setShowResetConfirm(false)} onReset={resetAll} />
      )}
    </div>
  );
}
