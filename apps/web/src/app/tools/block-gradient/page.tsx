import { toolInfo } from "../toolInfo";
import dynamic from "next/dynamic";
import { notFound } from "next/navigation";
import { getBlockGradientShare } from "@crabcraft/db/queries/web";
import BlockGradientPageContent from "@/components/BlockGradientPageContent";
import {
  BLOCK_GRADIENT_SHARE_ID_PATTERN,
  BLOCK_GRADIENT_SHARE_VERSION,
  normaliseBlockGradientShareState,
} from "@/lib/blockGradientShare";

const BlockGradient = dynamic(() => import("@/components/BlockGradient"));

const tool = toolInfo({
  slug: "block-gradient",
  title: "Minecraft Block Gradient Generator",
  description: "Create smooth Minecraft block gradients for building. Pick colours or blocks, adjust randomness, and preview a wall of blocks with accurate OkLAB colour matching — free online tool.",
  social: "Create smooth Minecraft block gradients for building. Pick colours or blocks and generate a gradient palette.",
  schema: "Create smooth Minecraft block gradients for building. Pick colours or blocks, adjust randomness, and preview a wall of blocks with accurate colour matching.",
  keywords: [
    "block gradient", "gradient generator", "building", "palette",
    "blocks", "colour matching", "OkLAB", "wall gradient",
  ],
});

export const metadata = tool.metadata;

export default async function BlockGradientPage({
  searchParams,
}: {
  searchParams: Promise<{ share?: string | string[] }>;
}) {
  const { share: shareId } = await searchParams;
  let initialState = null;

  if (shareId !== undefined) {
    if (
      typeof shareId !== "string" ||
      !BLOCK_GRADIENT_SHARE_ID_PATTERN.test(shareId)
    ) {
      notFound();
    }

    const share = await getBlockGradientShare(shareId);
    if (!share || share.version !== BLOCK_GRADIENT_SHARE_VERSION) {
      notFound();
    }
    initialState = normaliseBlockGradientShareState(share.state);
    if (!initialState) notFound();
  }

  return (
    <>
      {tool.script}
      <BlockGradientPageContent>
        <BlockGradient
          initialState={initialState}
          initialShareId={typeof shareId === "string" ? shareId : null}
        />
      </BlockGradientPageContent>
    </>
  );
}
