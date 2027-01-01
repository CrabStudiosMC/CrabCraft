"use client";

import { BarChart3, FlaskConical, Sparkles, Target } from "lucide-react";
import {
  bounded, DetailPanel, DetailRows, formatAmount, Metric, NumberSlider,
  Results, SettingsPanel, ToolHeader, useToolSettings,
} from "./Calculator";

const DEFAULTS = { currentLevel: 27, targetLevel: 30, progress: 0 };

function restore(saved: Record<string, unknown>) {
  return {
    currentLevel: bounded(saved.currentLevel ?? DEFAULTS.currentLevel, 0, 100),
    targetLevel: bounded(saved.targetLevel ?? DEFAULTS.targetLevel, 0, 100),
    progress: bounded(saved.progress, 0, 99),
  };
}

function totalXpForLevel(level: number) {
  if (level <= 16) return level * level + 6 * level;
  if (level <= 31) return 2.5 * level * level - 40.5 * level + 360;
  return 4.5 * level * level - 162.5 * level + 2220;
}

function xpToNextLevel(level: number) {
  if (level <= 15) return 2 * level + 7;
  if (level <= 30) return 5 * level - 38;
  return 9 * level - 158;
}

export default function XPCalculator() {
  const [{ currentLevel, targetLevel, progress }, update, reset] =
    useToolSettings("crabcraft-xp-calculator", DEFAULTS, restore);
  const nextLevel = xpToNextLevel(currentLevel);
  const currentXp = totalXpForLevel(currentLevel) + nextLevel * (progress / 100);
  const targetXp = totalXpForLevel(targetLevel);
  const neededXp = Math.max(0, Math.ceil(targetXp - currentXp));
  const bottlesAverage = Math.ceil(neededXp / 7);
  const pathPercent = targetLevel <= currentLevel ? 100 : (currentLevel / targetLevel) * 100;

  function summary() {
    return `Minecraft XP: level ${currentLevel} (${progress}%) to level ${targetLevel} needs ${neededXp} XP, about ${bottlesAverage} bottles of enchanting on average.`;
  }

  return (
    <div className="pt-24 pb-16">
      <div className="container mx-auto px-4 max-w-5xl">
        <ToolHeader title="XP Levels" subtitle="Calculate Minecraft XP needed between levels" />
        <div className="grid grid-cols-1 lg:grid-cols-3 gap-6">
          <SettingsPanel title="Levels" onReset={reset}>
            <div className="space-y-5">
              <NumberSlider label="Current Level" min={0} max={100} value={currentLevel}
                onChange={level => update({ currentLevel: level, targetLevel: Math.max(level, targetLevel) })}
              />
              <NumberSlider label="Target Level" min={0} max={100} value={targetLevel}
                onChange={targetLevel => update({ targetLevel })}
              />
              <div>
                <div className="flex items-center justify-between mb-1.5">
                  <span className="text-sm font-bold text-gray-600 dark:text-gray-400">Current Bar</span>
                  <span className="text-sm font-bold text-gray-500 dark:text-gray-400">{progress}%</span>
                </div>
                <input
                  type="range"
                  aria-label="Current Bar"
                  min={0}
                  max={99}
                  value={progress}
                  onChange={e => update({ progress: Number(e.target.value) })}
                  className="w-full cursor-pointer"
                />
              </div>
              <div className="grid grid-cols-3 gap-2">
                {[15, 30, 50].map(level => (
                  <button
                    key={level}
                    onClick={() => update({ targetLevel: level })}
                    className="py-2 rounded-xl bg-gray-100 dark:bg-white/10 hover:bg-gray-200 dark:hover:bg-white/20 text-gray-600 dark:text-gray-300 text-xs font-bold cursor-pointer transition-colors"
                  >
                    Level {level}
                  </button>
                ))}
              </div>
            </div>
          </SettingsPanel>

          <div className="lg:col-span-2 space-y-6">
            <Results label="Needed XP" value={`${formatAmount(neededXp)} XP`} copy={{ tool: "xp-calculator", text: summary }}>
              <Metric icon={<Target className="w-5 h-5 text-orange-500 mb-2" />} label="Levels" value={Math.max(0, targetLevel - currentLevel)} />
              <Metric icon={<FlaskConical className="w-5 h-5 text-green-500 mb-2" />} label="Bottles Avg" value={bottlesAverage} />
              <Metric icon={<Sparkles className="w-5 h-5 text-blue-500 mb-2" />} label="Next Level" value={nextLevel} />
              <Metric icon={<BarChart3 className="w-5 h-5 text-purple-500 mb-2" />} label="Target Total" value={Math.round(targetXp)} />
            </Results>
            <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
              <DetailPanel icon={Target} title="Level Path">
                <div className="h-5 rounded-full bg-paper overflow-hidden">
                  <div className="h-full bg-orange-500 transition-all" style={{ width: `${pathPercent}%` }} />
                </div>
                <div className="mt-3 flex items-center justify-between text-xs font-bold text-gray-500 dark:text-gray-400">
                  <span>Level {currentLevel}</span>
                  <span>Level {targetLevel}</span>
                </div>
              </DetailPanel>
              <DetailPanel secondary icon={FlaskConical} title="Bottle Range">
                <DetailRows rows={[
                  ["Best case", Math.ceil(neededXp / 11)],
                  ["Average", bottlesAverage],
                  ["Worst case", Math.ceil(neededXp / 3)],
                ]} />
              </DetailPanel>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
