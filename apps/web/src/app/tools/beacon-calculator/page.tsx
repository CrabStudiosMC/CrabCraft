import { toolInfo } from "../toolInfo";
import dynamic from "next/dynamic";

const BeaconCalculator = dynamic(() => import("@/components/BeaconCalculator"));

const tool = toolInfo({
  slug: "beacon-calculator",
  title: "Minecraft Beacon Calculator",
  description: "Calculate Minecraft beacon pyramid blocks, items, layers, and range — free online tool.",
  social: "Calculate beacon pyramid blocks, items, layers, and range.",
  schema: "Calculate Minecraft beacon pyramid blocks, items, layers, and range.",
  keywords: [
    "beacon calculator", "beacon pyramid", "pyramid blocks", "beacon range",
    "material calculator", "building tool",
  ],
});

export const metadata = tool.metadata;

export default function BeaconCalculatorPage() {
  return (
    <>
      {tool.script}
      <BeaconCalculator />
    </>
  );
}
