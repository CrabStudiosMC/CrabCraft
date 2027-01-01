import React from "react";

interface ColorSegment {
  text: string;
  color?: string;
  bold?: boolean;
  italic?: boolean;
  underline?: boolean;
  strikethrough?: boolean;
  obfuscated?: boolean;
}

const STANDARD_COLORS: Partial<Record<string, string>> = {
  "0": "#000000",
  "1": "#0000AA",
  "2": "#00AA00",
  "3": "#00AAAA",
  "4": "#AA0000",
  "5": "#AA00AA",
  "6": "#FFAA00",
  "7": "#AAAAAA",
  "8": "#555555",
  "9": "#5555FF",
  a: "#55FF55",
  b: "#55FFFF",
  c: "#FF5555",
  d: "#FF55FF",
  e: "#FFFF55",
  f: "#FFFFFF",
};

const DECORATIONS: Partial<Record<string, Exclude<keyof ColorSegment, "text" | "color">>> = {
  k: "obfuscated", l: "bold", m: "strikethrough", n: "underline", o: "italic",
};

export function parseMinecraftColors(raw: string): ColorSegment[] {
  const segments: ColorSegment[] = [];
  let style: Omit<ColorSegment, "text"> = {};
  let text = "";

  for (let i = 0; i < raw.length; i++) {
    const marker = raw[i];
    if ((marker !== "§" && marker !== "&") || i + 1 === raw.length) {
      text += marker;
      continue;
    }

    const code = raw[i + 1].toLowerCase();
    let color = STANDARD_COLORS[code];
    let length = 2;
    if (code === "#" && marker === "&" && /^[0-9a-f]{6}$/i.test(raw.slice(i + 2, i + 8))) {
      color = raw.slice(i + 1, i + 8).toUpperCase();
      length = 8;
    } else if (code === "x" && /^([&§])x(?:\1[0-9a-f]){6}$/i.test(raw.slice(i, i + 14))) {
      // Expanded hex codes repeat the same marker before each digit.
      color = "#" + raw.slice(i + 2, i + 14).replaceAll(marker, "").toUpperCase();
      length = 14;
    }

    const decoration = DECORATIONS[code];
    if (!color && !decoration && code !== "r") {
      if (marker === "§") i++; // Unknown section codes are discarded.
      else text += marker;
      continue;
    }
    if (text) segments.push({ text, ...style });
    text = "";
    if (decoration) style[decoration] = true;
    else style = { color };
    i += length - 1;
  }

  if (text) segments.push({ text, ...style });
  return segments;
}

// sRGB → linear
const lin = (c: number) => {
  const s = c / 255;
  return s <= 0.04045 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
};

function luminance(hex: string): number {
  const r = parseInt(hex.slice(1, 3), 16);
  const g = parseInt(hex.slice(3, 5), 16);
  const b = parseInt(hex.slice(5, 7), 16);
  return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);
}

function contrastRatio(l1: number, l2: number): number {
  const [hi, lo] = l1 > l2 ? [l1, l2] : [l2, l1];
  return (hi + 0.05) / (lo + 0.05);
}

/**
 * Blend a color toward white until it reaches the target contrast against
 * a colored background — used for nicknames on the orange profile header,
 * where similar hues (gold, orange) disappear entirely. Blending toward
 * white (rather than black) keeps bright nicks bright; the header's dark
 * text shadow handles whatever contrast this can't reach.
 */
function ensureContrastOn(hex: string, bgHex: string, target = 2): string {
  const bgL = luminance(bgHex);
  if (contrastRatio(luminance(hex), bgL) >= target) return hex;

  const r = parseInt(hex.slice(1, 3), 16);
  const g = parseInt(hex.slice(3, 5), 16);
  const b = parseInt(hex.slice(5, 7), 16);
  let lo = 0;
  let hi = 1;
  for (let i = 0; i < 8; i++) {
    const t = (lo + hi) / 2;
    const mixed =
      0.2126 * lin(r + (255 - r) * t) +
      0.7152 * lin(g + (255 - g) * t) +
      0.0722 * lin(b + (255 - b) * t);
    if (contrastRatio(mixed, bgL) >= target) hi = t;
    else lo = t;
  }
  const mix = (c: number) => Math.round(c + (255 - c) * hi);
  return (
    "#" +
    [mix(r), mix(g), mix(b)].map((c) => c.toString(16).padStart(2, "0")).join("")
  );
}

/** Darken colors that lack contrast against white (WCAG ~3:1). */
function ensureReadable(hex: string): string {
  const r = parseInt(hex.slice(1, 3), 16);
  const g = parseInt(hex.slice(3, 5), 16);
  const b = parseInt(hex.slice(5, 7), 16);

  const L = luminance(hex);

  // Contrast ratio against white (L=1): (1.05) / (L + 0.05)
  const contrast = 1.05 / (L + 0.05);
  if (contrast >= 3) return hex;

  // Scale RGB down to hit target luminance ≈ 0.3 (gives ~3:1 vs white)
  const scale = 0.55;
  const clamp = (v: number) =>
    Math.min(255, Math.max(0, Math.round(v * scale)));
  return (
    "#" +
    [clamp(r), clamp(g), clamp(b)]
      .map((c) => c.toString(16).padStart(2, "0"))
      .join("")
  );
}

export function ColoredNickname({
  raw,
  exact,
  contrastBg,
  shadow,
}: {
  raw: string;
  exact?: boolean;
  /** Lighten segments that would blend into this background color. */
  contrastBg?: string;
  /** Minecraft-style dark drop shadow behind each glyph. */
  shadow?: boolean;
}) {
  const segments = parseMinecraftColors(raw);

  return (
    <span className="inline-flex">
      {segments.map((seg, i) => {
        const style: React.CSSProperties = {};
        if (seg.color) {
          style.color = contrastBg
            ? ensureContrastOn(seg.color, contrastBg)
            : exact
              ? seg.color
              : ensureReadable(seg.color);
        }
        if (shadow) style.textShadow = "0.07em 0.07em 0 rgba(0,0,0,0.45)";
        if (seg.bold) style.fontWeight = "bold";
        if (seg.italic) style.fontStyle = "italic";

        const decorations: string[] = [];
        if (seg.underline) decorations.push("underline");
        if (seg.strikethrough) decorations.push("line-through");
        if (decorations.length) style.textDecoration = decorations.join(" ");

        return (
          <span key={i} style={style}>
            {seg.text}
          </span>
        );
      })}
    </span>
  );
}
