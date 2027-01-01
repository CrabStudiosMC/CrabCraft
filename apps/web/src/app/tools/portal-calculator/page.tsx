import { toolInfo } from "../toolInfo";
import dynamic from "next/dynamic";

const NetherPortalCalculator = dynamic(
  () => import("@/components/NetherPortalCalculator")
);

const tool = toolInfo({
  slug: "portal-calculator",
  title: "Minecraft Nether Portal Coordinates",
  description: "Convert coordinates between the Overworld and Nether in Minecraft. Bidirectional calculator with portal linking guide — free online tool.",
  social: "Convert coordinates between the Overworld and Nether in Minecraft. Bidirectional calculator with portal linking guide.",
  keywords: [
    "nether portal calculator", "coordinate converter", "overworld to nether", "nether to overworld",
    "portal linking", "nether coordinates", "portal calculator", "building tool",
  ],
});

export const metadata = tool.metadata;

export default function NetherPortalPage() {
  return (
    <>
      {tool.script}
      <NetherPortalCalculator />
    </>
  );
}
