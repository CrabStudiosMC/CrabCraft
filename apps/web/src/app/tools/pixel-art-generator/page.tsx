import { toolInfo } from "../toolInfo";
import dynamic from "next/dynamic";

const PixelArtGenerator = dynamic(
  () => import("@/components/PixelArtGenerator"),
);

const tool = toolInfo({
  slug: "pixel-art-generator",
  title: "Minecraft Pixel Art Generator",
  description: "Turn any image into Minecraft pixel art made from real block textures. Upload an image, choose the detail level, and download your block mosaic — free online tool.",
  social: "Upload an image and turn it into pixel art made from real Minecraft block textures.",
  schema: "Turn an uploaded image into pixel art made from Minecraft block textures.",
  keywords: [
    "pixel art generator", "Minecraft pixel art", "block art", "image to blocks",
    "block mosaic", "building tool",
  ],
});

export const metadata = tool.metadata;

export default function PixelArtGeneratorPage() {
  return (
    <>
      {tool.script}
      <PixelArtGenerator />
    </>
  );
}
