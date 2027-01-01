import { describe, expect, test } from "bun:test";
import { ButtonStyle, ComponentType, SeparatorSpacingSize } from "discord.js";
import { renderComponent, renderMarkdown, safeExternalUrl } from "../src/utils/transcript.js";

describe("transcript links", () => {
  test("keeps ordinary HTTPS links", () => {
    const html = renderMarkdown("[site](https://example.com/path?q=1&next=2)");

    expect(html).toContain('href="https://example.com/path?q=1&amp;next=2"');
    expect(html).toContain('rel="noopener noreferrer"');
  });

  test("removes active-content link schemes", () => {
    for (const value of [
      "javascript:alert(1)",
      "data:text/html,<script>alert(1)</script>",
      "file:///etc/passwd",
    ]) {
      const html = renderMarkdown(`[open](${value})`);
      expect(html).not.toContain("href=");
      expect(html).toContain("unsafe link removed");
    }
  });

  test("accepts only HTTP and HTTPS as external URLs", () => {
    expect(safeExternalUrl("https://example.com")).toBe("https://example.com/");
    expect(safeExternalUrl("http://example.com")).toBe("http://example.com/");
    expect(safeExternalUrl("JaVaScRiPt:alert(1)")).toBeNull();
    expect(safeExternalUrl("//example.com/path")).toBeNull();
  });
});

test("nested Discord components preserve layout and sanitize links and text", () => {
  const html = renderComponent({
    type: ComponentType.Container,
    accent_color: 0xbada55,
    components: [
      {
        type: ComponentType.Section,
        components: [{ type: ComponentType.TextDisplay, content: "**Hi**" }],
        accessory: {
          type: ComponentType.Thumbnail,
          media: { url: "https://example.com/avatar" },
          description: 'a "photo"',
        },
      },
      { type: ComponentType.Separator, divider: false, spacing: SeparatorSpacingSize.Large },
      {
        type: ComponentType.MediaGallery,
        items: [{ media: { url: "https://example.com/image" } }, { media: { url: "file:///private" } }],
      },
      {
        type: ComponentType.ActionRow,
        components: [
          { type: ComponentType.Button, style: ButtonStyle.Success, disabled: true,
            custom_id: "yes", label: "<Accept>", emoji: { name: "✅" } },
          { type: ComponentType.Button, style: ButtonStyle.Link, label: "Home", url: "https://example.com" },
          { type: ComponentType.Button, style: ButtonStyle.Link, label: "Unsafe", url: "javascript:alert(1)" },
        ],
      },
    ],
  });
  expect(html).toContain("border-left-color: #bada55");
  expect(html).toContain("<strong>Hi</strong>");
  expect(html).toContain('alt="a &quot;photo&quot;"');
  expect(html).toContain("v2-spacer-lg");
  expect(html).toContain("https://example.com/image");
  expect(html).toContain("v2-btn-success v2-btn-disabled");
  expect(html).toContain("✅ &lt;Accept&gt;");
  expect(html).toContain('href="https://example.com/"');
  expect(html).not.toContain("file:");
  expect(html).not.toContain("javascript:");
});
