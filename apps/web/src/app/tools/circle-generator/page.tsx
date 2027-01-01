import { toolInfo } from "../toolInfo";
import dynamic from "next/dynamic";

const CircleGenerator = dynamic(() => import("@/components/CircleGenerator"));

const tool = toolInfo({
  slug: "circle-generator",
  title: "Minecraft Circle & Oval Generator",
  description: "Generate pixel-perfect Minecraft circles and ovals for building. Set width and height, choose outline, filled, or thick modes — free online tool.",
  social: "Generate pixel-perfect Minecraft circles and ovals for building. Set width and height, choose outline, filled, or thick modes.",
  keywords: [
    "circle generator", "oval generator", "pixel circle", "pixel oval",
    "building", "block circle", "outline", "filled circle", "building tool",
  ],
});

export const metadata = tool.metadata;

export default function CirclePage() {
  return (
    <>
      {tool.script}
      <CircleGenerator />
    </>
  );
}
