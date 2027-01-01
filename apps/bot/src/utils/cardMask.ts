import { getSvgPath } from "figma-squircle";

// Match the site's superellipse corners. All measurements are in CSS pixels.
export function squircle(width: number, height: number, cornerRadius: number) {
  const d = getSvgPath({ width, height, cornerRadius, cornerSmoothing: 1 });
  const svg = Buffer.from(
    `<svg xmlns="http://www.w3.org/2000/svg" width="${width}" height="${height}"><path d="${d}" fill="#fff"/></svg>`,
  ).toString("base64");
  return {
    maskImage: `url("data:image/svg+xml;base64,${svg}")`,
    maskSize: `${width}px ${height}px`,
    maskRepeat: "no-repeat",
  } as const;
}
