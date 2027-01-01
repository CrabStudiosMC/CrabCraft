import type { Metadata } from "next";

export function toolInfo({
  slug, title, description, social, schema = social, keywords,
}: {
  slug: string;
  title: string;
  description: string;
  social: string;
  schema?: string;
  keywords: string[];
}) {
  const url = `https://www.crabcraft.net/tools/${slug}`;
  const metadata: Metadata = {
    title,
    description,
    alternates: { canonical: url },
    openGraph: { title: `${title} - CrabCraft`, description: social, url, images: ["/logo.png"] },
    keywords: ["Minecraft", ...keywords],
  };
  const jsonLd = {
    "@context": "https://schema.org",
    "@type": "WebApplication",
    name: title,
    description: schema,
    url,
    applicationCategory: "GameApplication",
    operatingSystem: "Any",
    offers: { "@type": "Offer", price: "0", priceCurrency: "USD" },
  };
  const script = (
    <script
      type="application/ld+json"
      dangerouslySetInnerHTML={{ __html: JSON.stringify(jsonLd).replace(/</g, "\\u003c") }}
    />
  );
  return { metadata, script };
}
