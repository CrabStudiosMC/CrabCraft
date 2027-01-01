import { toolInfo } from "../toolInfo";
import dynamic from "next/dynamic";

const XPCalculator = dynamic(() => import("@/components/XPCalculator"));

const tool = toolInfo({
  slug: "xp-calculator",
  title: "Minecraft XP Levels",
  description: "Calculate Minecraft XP needed between levels, including enchanting bottle estimates and target level totals — free online tool.",
  social: "Calculate XP needed between Minecraft levels with bottle estimates and target totals.",
  schema: "Calculate Minecraft XP needed between levels, including enchanting bottle estimates and target level totals.",
  keywords: [
    "XP calculator", "experience calculator", "level calculator", "enchanting",
    "bottle o enchanting", "XP levels",
  ],
});

export const metadata = tool.metadata;

export default function XPCalculatorPage() {
  return (
    <>
      {tool.script}
      <XPCalculator />
    </>
  );
}
