import type { Metadata } from "next";
import dynamic from "next/dynamic";
import type { HuntKind } from "@/lib/huntCatalogue";

const BlockHunt = dynamic(() => import("@/components/BlockHunt"));

const games = {
  block: {
    name: "Block Hunt",
    summary: "Use up to six clues to identify the mystery block, then share how quickly you found it.",
    social: "Use up to six clues to identify today's mystery Minecraft block.",
  },
  item: {
    name: "Item Hunt",
    summary: "Reveal up to six clues, identify the mystery item, and share your result.",
    social: "Reveal up to six clues and identify today's mystery Minecraft item.",
  },
  mob: {
    name: "Mob Hunt",
    summary: "Work through up to six clues, name the mystery mob, and share your result.",
    social: "Identify today's mystery Minecraft mob from up to six clues.",
  },
};

function gameUrl(kind: HuntKind) {
  return `https://www.crabcraft.net/games/${kind}-hunt`;
}

export function huntMetadata(kind: HuntKind): Metadata {
  const { name, summary, social } = games[kind];
  const title = `${name} | Daily Minecraft Guessing Game`;
  const url = gameUrl(kind);
  return {
    title,
    description: `Play ${name}, a free daily Minecraft ${kind} guessing game. ${summary}`,
    alternates: { canonical: url },
    openGraph: { title, description: social, url, images: ["/logo.png"] },
    twitter: { card: "summary", title, description: social },
  };
}

export default function HuntPage({ kind }: { kind: HuntKind }) {
  const { name } = games[kind];
  const jsonLd = {
    "@context": "https://schema.org",
    "@type": "WebApplication",
    name,
    alternateName: `Minecraft ${name}`,
    description: `A free daily Minecraft ${kind} guessing game with up to six clues.`,
    url: gameUrl(kind),
    applicationCategory: "GameApplication",
    operatingSystem: "Any",
    browserRequirements: "Requires JavaScript",
    isAccessibleForFree: true,
    offers: { "@type": "Offer", price: "0", priceCurrency: "GBP" },
    publisher: { "@type": "Organization", name: "CrabCraft", url: "https://www.crabcraft.net" },
  };
  return (
    <>
      <script type="application/ld+json" dangerouslySetInnerHTML={{ __html: JSON.stringify(jsonLd) }} />
      <BlockHunt kind={kind} />
    </>
  );
}
