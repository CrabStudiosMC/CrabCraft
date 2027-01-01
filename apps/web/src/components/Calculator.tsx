"use client";

import { useEffect, useState, type ReactNode } from "react";
import { createPortal } from "react-dom";
import { Check, Copy, RotateCcw, type LucideIcon } from "lucide-react";
import { trackUmamiEventOnce } from "@/lib/umami";
import ResetConfirmation from "./ResetConfirmation";
import Squircle from "./Squircle";

export const formatAmount = new Intl.NumberFormat("en-US").format;

export function trackTool(tool: string, action: string) {
  trackUmamiEventOnce(tool, "tool-used", { tool, action });
}

export function isRecord(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}

export function bounded(value: unknown, min: number, max: number) {
  return Math.max(min, Math.min(max, Number(value) || 0));
}

// The initial server and browser render must match. Do not write defaults
// until the tool has had a chance to validate its saved settings.
export function useToolSettings<T extends object>(
  key: string, defaults: T, restore: (saved: Record<string, unknown>) => T,
  shared: T | null = null,
) {
  const [state, setState] = useState<T | null>(null);
  useEffect(() => {
    try {
      const saved: unknown = shared ?? JSON.parse(localStorage.getItem(key) ?? "null");
      setState(isRecord(saved) ? restore(saved) : defaults);
    } catch {
      setState(defaults);
    }
  }, [key, defaults, restore, shared]);

  useEffect(() => {
    if (!state) return;
    try {
      localStorage.setItem(key, JSON.stringify(state));
    } catch {
      // Calculators still work when storage is blocked or full.
    }
  }, [key, state]);

  const update = (patch: Partial<T>) => setState(prev => ({ ...(prev ?? defaults), ...patch }));
  return [state ?? defaults, update, () => setState(defaults), state !== null] as const;
}

export function ToolHeader({ title, subtitle }: { title: string; subtitle: string }) {
  return (
    <div className="text-center mb-10 animate-in">
      <h1 className="text-4xl lg:text-5xl font-bold text-orange-500 font-mc">{title}</h1>
      <p className="mt-2 text-gray-600 dark:text-gray-400">{subtitle}</p>
    </div>
  );
}

export function SettingsPanel({ title, onReset, children, coordinates = false, className = "" }: {
  title: string;
  onReset: () => void;
  children: ReactNode;
  coordinates?: boolean;
  className?: string;
}) {
  const [open, setOpen] = useState(false);
  return (
    <Squircle className={`p-6 bg-paper-2 shadow-sm animate-in ${className}`} style={{ animationDelay: "0.1s" }}>
      <div className={`flex items-center justify-between ${coordinates ? "mb-6" : "mb-4"}`}>
        <span className="text-sm font-bold text-gray-700 dark:text-gray-300">{title}</span>
        <button
          onClick={() => setOpen(true)}
          aria-label={coordinates ? "Reset all coordinates" : "Reset all settings"}
          className="flex items-center gap-1.5 text-xs font-bold text-gray-400 hover:text-orange-500 transition-colors cursor-pointer"
        >
          <RotateCcw className="w-3.5 h-3.5" />
          Reset
        </button>
      </div>
      {children}
      {open && createPortal(
        <ResetConfirmation onClose={() => setOpen(false)} onReset={onReset} />,
        document.body,
      )}
    </Squircle>
  );
}

export function NumberSlider({ label, value, min, max, onChange }: {
  label: string;
  value: number;
  min: number;
  max: number;
  onChange: (value: number) => void;
}) {
  const input = {
    "aria-label": label, min, max, value,
    onChange: (e: React.ChangeEvent<HTMLInputElement>) => onChange(bounded(e.target.value, min, max)),
  };
  return (
    <div className="flex-1">
      <div className="flex items-center justify-between mb-1.5">
        <span className="text-sm font-bold text-gray-600 dark:text-gray-400">{label}</span>
        <input type="number" {...input}
          className="w-16 text-right text-sm font-bold bg-gray-100 dark:bg-white/10 rounded-lg px-2 py-1 text-gray-700 dark:text-gray-200 outline-none"
        />
      </div>
      <input type="range" {...input} className="w-full cursor-pointer" />
    </div>
  );
}

export function Results({ label, value, copy, children }: {
  label: string;
  value: ReactNode;
  copy?: { tool: string; text: () => string };
  children: ReactNode;
}) {
  const [copied, setCopied] = useState(false);
  const Icon = copied ? Check : Copy;
  return (
    <Squircle className="p-6 bg-paper-2 shadow-sm animate-in" style={{ animationDelay: "0.15s" }}>
      <div className={copy ? "flex flex-col sm:flex-row sm:items-start sm:justify-between gap-4 mb-6" : "mb-5"}>
        <div>
          <span className="text-sm font-bold text-gray-500 dark:text-gray-400">{label}</span>
          <p className="mt-2 text-2xl lg:text-3xl font-bold text-gray-800 dark:text-gray-100">{value}</p>
        </div>
        {copy && (
          <button
            onClick={() => {
              navigator.clipboard.writeText(copy.text());
              setCopied(true);
              setTimeout(() => setCopied(false), 1500);
            }}
            data-umami-event="tool-result-copied"
            data-umami-event-tool={copy.tool}
            data-umami-event-result="summary"
            className="inline-flex items-center justify-center gap-2 rounded-xl bg-orange-500 hover:bg-orange-600 text-white font-bold px-4 py-2.5 text-sm transition-colors cursor-pointer active:scale-95"
          >
            <Icon className="w-4 h-4" />
            {copied ? "Copied" : "Copy"}
          </button>
        )}
      </div>
      <div className="grid grid-cols-2 lg:grid-cols-4 gap-3">{children}</div>
    </Squircle>
  );
}

export function Metric({ icon, label, value, truncate = false }: {
  icon: ReactNode;
  label: string;
  value: number | string;
  truncate?: boolean;
}) {
  return (
    <div className={`rounded-2xl bg-paper p-4 ${truncate ? "min-w-0" : ""}`}>
      {icon}
      <p className="text-xl font-bold text-gray-800 dark:text-gray-100">
        {typeof value === "number" ? formatAmount(value) : value}
      </p>
      <p className={`text-xs font-bold text-gray-400 ${truncate ? "truncate" : ""}`}>{label}</p>
    </div>
  );
}

export function DetailPanel({ icon: Icon, title, secondary, children }: {
  icon: LucideIcon;
  title: string;
  secondary?: boolean;
  children: ReactNode;
}) {
  return (
    <Squircle className="p-6 bg-paper-2 shadow-sm animate-in" style={{ animationDelay: secondary ? "0.25s" : "0.2s" }}>
      <div className="flex items-center gap-2 mb-4">
        <div className={`p-1.5 rounded-lg ${secondary ? "bg-blue-500/10" : "bg-orange-500/10"}`}>
          <Icon className={`w-4 h-4 ${secondary ? "text-blue-500" : "text-orange-500"}`} />
        </div>
        <h2 className="text-sm font-bold text-gray-700 dark:text-gray-300">{title}</h2>
      </div>
      {children}
    </Squircle>
  );
}

export function DetailRows({ rows }: { rows: [string, string | number][] }) {
  return (
    <div className="space-y-3 text-sm text-gray-600 dark:text-gray-400">
      {rows.map(([label, value]) => (
        <div key={label} className="flex items-start justify-between gap-4">
          <span>{label}</span>
          <span className="text-right font-bold text-gray-800 dark:text-gray-100">
            {typeof value === "number" ? formatAmount(value) : value}
          </span>
        </div>
      ))}
    </div>
  );
}
