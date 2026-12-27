import { readFileSync } from "node:fs";

// Original CrabCraft symbols for the Deep Freeze additions. Render them only
// when building the atlases, at their native 32px size.
const previews: Record<string, string> = {
  "ice-crystal": `
    <path fill="#4183c5" d="M2 16l4-4 8 7V6l5-5 4 5-3 14 7-6 3 2-3 9-10 6L5 25z"/>
    <path fill="#89edff" d="M15 7l4-4-2 25-4-9zM3 16l3-2 7 13-6-3zM21 21l6-5-5 10-4 2z"/>
    <path fill="#f7ffff" d="M15 7l4-4 2 3-3 3-3 9zM6 14l7 7v4zM21 21l6-5-5 8z"/>`,
  icicle: `
    <path fill="#3c80ba" d="M7 2h19l-3 10-3 4-3 15-6-14v-4z"/>
    <path fill="#8ddafa" d="M7 2h16l-5 13-1 12-6-14z"/>
    <path fill="#e8feff" d="M7 2h8l-1 7 2 12-5-9zM16 2h6l-3 5h-3z"/>`,
  "frostbite-spawn-egg": `
    <path fill="#295168" d="M12 2h8v2h3v4h2v5h2v11h-2v3h-4v2H11v-2H7v-3H5V13h2V8h2V4h3z"/>
    <path fill="#8ee8d8" d="M12 4h8v2h3v7h2v9h-3v3H11v-2H7V13h2V8h3z"/>
    <path fill="#488398" d="M15 4h5v5h-5zM7 15h5v5H7zM19 13h4v5h-4zM14 21h5v4h-5z"/>
    <path fill="#eeffff" d="M11 10h5v3h-5z"/>`,
  "music-disc-flurry": `
    <circle cx="16" cy="16" r="15" fill="#23293e"/>
    <circle cx="16" cy="16" r="11" fill="none" stroke="#414862" stroke-width="3"/>
    <path fill="#7889a2" d="M4 13l9-9-4 9zM20 27l8-9-4 8z"/>
    <circle cx="16" cy="16" r="6" fill="#74dded"/>
    <path fill="#fff" d="M15 10h2v12h-2zM10 15h12v2H10z"/>
    <circle cx="16" cy="16" r="2" fill="#19273d"/>`,
  frostbite: `
    <path fill="#24466b" d="M13 1h6v5l5-3 5 6-5 4h7v6h-7l5 4-5 6-5-3v5h-6v-5l-5 3-5-6 5-4H1v-6h7L3 9l5-6 5 3z"/>
    <path stroke="#81e2f5" stroke-width="3" d="M16 3v26M3 16h26M7 7l18 18M7 25L25 7"/>
    <path fill="#193d5c" d="M9 11h14v10H9z"/>
    <path fill="#fff" d="M10 12l5 2v3h-5zM22 12l-5 2v3h5zM13 19h6v2h-6z"/>`,
};

// Back corner, projected edge lengths and height in pixels.
function box(colour: string, x: number, y: number, width: number, depth: number, height: number, bricks = false) {
  function face(startX: number, startY: number, length: number, slope: 1 | -1) {
    let seams = "";
    if (bricks) {
      for (let row = 0; row < height; row += 5) {
        if (row > 0) seams += `M0 ${row}h${length}`;
        seams += `M${length * (row % 10 ? 0.75 : 0.25)} ${row}v${Math.min(5, height - row)}`;
      }
    }
    return `<g transform="matrix(${slope},0.5,0,1,${startX},${startY})">
      <rect width="${length}" height="${height}" fill="#142948" opacity="${slope === 1 ? 0.18 : 0.36}"/>
      <path d="${seams}" opacity=".4" stroke="#345071" stroke-width="1" fill="none"/>
    </g>`;
  }
  return `<path fill="${colour}" d="M${x} ${y}l${width} ${width / 2}v${height}l${-depth} ${depth / 2} ${-width} ${-width / 2}v${-height}z"/>
    ${face(x - depth, y + depth / 2, width, 1)}${face(x + width, y + width / 2, depth, -1)}`;
}

function cube(colour: string, bricks = false) {
  return box(colour, 16, 2, 14, 14, 14, bricks);
}

for (const [material, colour] of Object.entries({
  "calcite": "#e1d7c8",
  "polished-calcite": "#f5e8d6",
  "polished-calcite-brick": "#ece1d5",
  "snow-brick": "#f1fbff",
  "packed-ice-brick": "#9fdbff",
})) {
  const bricks = material.endsWith("-brick");
  if (material !== "calcite") previews[material + (bricks ? "s" : "")] = cube(colour, bricks);
  previews[material + "-slab"] = box(colour, 16, 9, 14, 14, 7, bricks);
  previews[material + "-stairs"] = box(colour, 16, 2, 14, 7, 14, bricks) + box(colour, 9, 12.5, 14, 7, 7, bricks);
  previews[material + "-wall"] = box(colour, 10, 5, 8, 8, 14, bricks) + box(colour, 15, 10, 10, 5, 10, bricks)
    + box(colour, 23, 11.5, 8, 8, 14, bricks);
}

previews["calcite-pillar"] = cube("#e6dbc9") +
  '<path stroke="#817369" stroke-width="2" opacity=".6" d="M6 12v12M11 14v12M20 15v12M25 12v12"/>';
previews["brittle-ice"] = cube("#a2e3fa") +
  '<path stroke="#447798" stroke-width="2" fill="none" d="M6 7l11 1-4 3 6 3 1 7 5 1M17 8l5-4"/>';
previews["chiseled-packed-ice"] = cube("#90d2f9") +
  '<path fill="none" stroke="#eafdff" d="M5 13l8 4v8l-8-4zM19 17l8-4v8l-8 4z"/>';
previews["chiseled-soulshale"] = cube("#495571") +
  '<path stroke="#62e6e1" stroke-width="2" d="M5 15l8 4M6 20l6 3M19 19l8-4M20 23l6-3"/>';

export function localHuntPreview(id: string): Buffer | undefined {
  if (id === "ice-ball") {
    return readFileSync(new URL("../public/advancements/icons/adventure_what_goes_around_comes_around.svg", import.meta.url));
  }
  if (!Object.hasOwn(previews, id)) return;
  return Buffer.from(`<svg xmlns="http://www.w3.org/2000/svg" width="32" height="32" shape-rendering="crispEdges">${previews[id]}</svg>`);
}
