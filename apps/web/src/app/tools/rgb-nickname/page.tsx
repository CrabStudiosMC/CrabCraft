import { toolInfo } from "../toolInfo";
import dynamic from "next/dynamic";

const RGBGenerator = dynamic(() => import("@/components/RGBGenerator"));

const tool = toolInfo({
  slug: "rgb-nickname",
  title: "Minecraft RGB Nickname Generator",
  description: "Create gradient RGB nicknames for Minecraft. Generate coloured text with MiniMessage, hex codes, and section symbols. Copy the /nick command instantly — free online tool.",
  social: "Create gradient RGB nicknames for Minecraft. Generate coloured text and copy the /nick command instantly.",
  schema: "Create gradient RGB nicknames for Minecraft. Generate coloured text with MiniMessage, hex codes, and section symbols.",
  keywords: [
    "RGB", "nickname", "gradient", "text",
    "color codes", "MiniMessage", "nick command", "coloured name",
  ],
});

export const metadata = tool.metadata;

export default function RGBPage() {
  return (
    <>
      {tool.script}
      <RGBGenerator />
    </>
  );
}
