import { toolInfo } from "../toolInfo";
import dynamic from "next/dynamic";

const EnchantmentPlanner = dynamic(
  () => import("@/components/EnchantmentPlanner")
);

const tool = toolInfo({
  slug: "enchantment-planner",
  title: "Minecraft Enchantment Planner",
  description: "Plan compatible Minecraft enchantments for swords, spears, tools, bows, armor, tridents, maces, elytra, and fishing rods — free online tool.",
  social: "Build compatible Minecraft enchantment loadouts with item icons, conflicts, max levels, and commands.",
  schema: "Plan compatible Minecraft enchantments for gear with conflicts, max levels, and commands.",
  keywords: [
    "enchantment planner", "enchantment calculator", "enchantments", "best enchantments",
    "Minecraft tools", "armor enchantments", "weapon enchantments",
  ],
});

export const metadata = tool.metadata;

export default function EnchantmentPlannerPage() {
  return (
    <>
      {tool.script}
      <EnchantmentPlanner />
    </>
  );
}
