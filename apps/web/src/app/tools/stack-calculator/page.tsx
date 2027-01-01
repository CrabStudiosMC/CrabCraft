import { toolInfo } from "../toolInfo";
import dynamic from "next/dynamic";

const StackCalculator = dynamic(() => import("@/components/StackCalculator"));

const tool = toolInfo({
  slug: "stack-calculator",
  title: "Minecraft Stack Calculator",
  description: "Convert Minecraft item counts into stacks, shulker boxes, double chests, and split materials between builders — free online tool.",
  social: "Convert item counts into stacks, shulker boxes, double chests, and builder splits.",
  schema: "Convert Minecraft item counts into stacks, shulker boxes, double chests, and builder splits.",
  keywords: [
    "stack calculator", "shulker calculator", "item calculator", "material calculator",
    "storage calculator", "double chest", "building tool",
  ],
});

export const metadata = tool.metadata;

export default function StackCalculatorPage() {
  return (
    <>
      {tool.script}
      <StackCalculator />
    </>
  );
}
