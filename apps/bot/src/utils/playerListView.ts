import { fetchWithTimeout } from "./http.js";
import path from "path";
import { fileURLToPath } from "url";
import sharp from "sharp";

export interface OnlinePlayer {
  username: string;
  uuid: string;
  nickname: string | null;
  nickname_raw: string | null;
  ping: number | null;
  server: string | null;
}

export interface OnlinePlayers {
  count: number;
  players: OnlinePlayer[];
}

interface ApiPlayer {
  username?: unknown;
  uuid?: unknown;
  nickname?: unknown;
  nickname_raw?: unknown;
  ping?: unknown;
  server?: unknown;
}

interface ApiPlayersResponse {
  count?: unknown;
  players?: unknown;
}

interface RawImage {
  data: Buffer;
  width: number;
  height: number;
}

interface TextSegment {
  text: string;
  color: string;
  bold: boolean;
  underline: boolean;
  strikethrough: boolean;
  italic: boolean;
}

interface Glyph {
  texture: "ascii" | "nonlatin";
  sx: number;
  sy: number;
  width: number;
  height: number;
  advance: number;
}

interface FontContext {
  textures: {
    ascii: RawImage;
    nonlatin: RawImage;
  };
  glyphs: Map<number, Glyph>;
}

export interface PlayerListImageOptions {
  seasonName?: string;
  showAvatar?: boolean;
  showPing?: boolean;
  maxPlayers?: number;
  fetchAvatars?: boolean;
}

const FETCH_TIMEOUT_MS = 5000;
const AVATAR_FETCH_TIMEOUT_MS = 3000;

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ASSET_DIR = path.resolve(__dirname, "../../assets/player-list");
const FONT_TEXTURE_PATH = path.join(ASSET_DIR, "ascii.png");
const NONLATIN_FONT_TEXTURE_PATH = path.join(ASSET_DIR, "nonlatin_european.png");
const SCALE = 2;
const TABLIST_SINGLE_COLUMN_LIMIT = 20;
const TABLIST_PLAYER_DISPLAY_LIMIT = 80;
const TABLIST_BACKGROUND = parseHex("#444444");
const TABLIST_PLAYER_BACKGROUND = parseHex("#6b6b6b");
const CHAT_COLOR_BACKGROUND_FACTOR = 0.19;
const TEXT_Y_OFFSET = 1;
const DECORATION_PADDING = 48;
const TITLE_MIN_PADDING = 128;
const HEADER_RULE_MIN_SPACES = 6;
const FOOTER_RULE_MIN_SPACES = 18;
const CRABCRAFT_TITLE = "<#fca800>ᴄʀᴀʙᴄʀᴀғᴛ";

const NONLATIN_GLYPHS = new Map<number, [number, number]>([
  [0x026a, [12, 9]],
  [0x0493, [8, 12]],
  [0x1d00, [7, 37]],
  [0x0299, [8, 37]],
  [0x1d04, [9, 37]],
  [0x1d07, [11, 37]],
  [0x0274, [3, 38]],
  [0x1d0f, [4, 38]],
  [0x0280, [7, 38]],
  [0x1d1b, [9, 38]],
  [0x1d20, [11, 38]],
]);

const LEGACY_COLORS: Record<string, string> = {
  "0": "#000000",
  "1": "#0000aa",
  "2": "#00aa00",
  "3": "#00aaaa",
  "4": "#aa0000",
  "5": "#aa00aa",
  "6": "#ffaa00",
  "7": "#aaaaaa",
  "8": "#555555",
  "9": "#5555ff",
  a: "#55ff55",
  b: "#55ffff",
  c: "#ff5555",
  d: "#ff55ff",
  e: "#ffff55",
  f: "#ffffff",
};

const fontTexture = loadRawImage(FONT_TEXTURE_PATH);
const nonlatinFontTexture = loadRawImage(NONLATIN_FONT_TEXTURE_PATH);
const pingTextures = Promise.all(["unknown", 5, 4, 3, 2, 1].map(
  level => loadRawImage(path.join(ASSET_DIR, `ping_${level}.png`)),
));
let fontContext: Promise<FontContext> | null = null;
const avatarCache = new Map<string, RawImage | null>();

export async function fetchOnlinePlayers(apiUrl: string): Promise<OnlinePlayers | null> {
  try {
    const res = await fetchWithTimeout(`${apiUrl}/players`, {}, FETCH_TIMEOUT_MS);
    if (!res.ok) return null;

    return parseOnlinePlayers((await res.json()) as ApiPlayersResponse);
  } catch {
    return null;
  }
}

export async function generatePlayerListImage(
  data: OnlinePlayers,
  options: PlayerListImageOptions = {},
): Promise<Buffer> {
  const showAvatar = options.showAvatar ?? true;
  const showPing = options.showPing ?? true;
  const maxPlayers = options.maxPlayers ?? TABLIST_PLAYER_DISPLAY_LIMIT;
  const fetchAvatars = options.fetchAvatars ?? true;
  const font = await getFontContext();
  const pings = await pingTextures;
  const players = [...data.players]
    .sort((a, b) => a.username.localeCompare(b.username, undefined, { sensitivity: "base" }))
    .slice(0, Math.max(0, maxPlayers));

  const parsedNames = players.map((player) =>
    parseMinecraftText(player.nickname_raw || player.nickname || player.username),
  );
  const textWidths = parsedNames.map((name) => measureText(name, font));
  let masterOffsetX = Math.max(1, ...textWidths.map((width) => width + (showAvatar ? 18 : 2)));
  masterOffsetX += showPing ? 26 : 2;

  const columnCount = Math.floor((Math.max(players.length, 1) - 1) / TABLIST_SINGLE_COLUMN_LIMIT) + 1;
  const playersPerColumn = Math.max(1, Math.ceil(players.length / columnCount));
  const listWidth = ((masterOffsetX + 2) * columnCount) + 2;
  const listHeight = playersPerColumn * 18 + 2;

  const { headerLines, footerLines } = getDecorationLines(data.count, listWidth, font, options.seasonName);
  const decorationWidths = [...headerLines, ...footerLines].map((line) => measureText(line, font));
  const imageWidth = Math.max(listWidth, ...decorationWidths.map((width) => width + 4));
  const listY = headerLines.length > 0 ? headerLines.length * 18 + 2 : 0;
  const footerY = listY + listHeight + 1;
  const imageHeight = footerLines.length > 0
    ? footerY + footerLines.length * 18 + 2
    : listY + listHeight;
  const image = createImage(imageWidth, imageHeight, TABLIST_BACKGROUND);

  headerLines.forEach((line, index) => {
    const width = measureText(line, font);
    drawText(image, font, line, Math.floor((imageWidth - width) / 2), TEXT_Y_OFFSET + index * 18);
  });

  const listX = Math.floor((imageWidth - listWidth) / 2);
  drawRect(image, listX, listY, listWidth, listHeight, TABLIST_BACKGROUND);

  const avatars = showAvatar
    ? await Promise.all(players.map((player) => fetchAvatar(player.uuid, fetchAvatars)))
    : [];

  players.forEach((player, index) => {
    const column = Math.floor(index / playersPerColumn);
    const row = index % playersPerColumn;
    const x = listX + 2 + ((masterOffsetX + 2) * column);
    const y = listY + 2 + row * 18;

    drawRect(image, x, y, masterOffsetX, 16, TABLIST_PLAYER_BACKGROUND);

    if (showAvatar) {
      drawAvatar(image, avatars[index] ?? null, x, y);
    }

    drawText(image, font, parsedNames[index], x + (showAvatar ? 18 : 2), y);

    if (showPing) {
      drawPing(image, pings, player.ping ?? -1, x + masterOffsetX - 22, y);
    }
  });

  footerLines.forEach((line, index) => {
    const width = measureText(line, font);
    drawText(image, font, line, Math.floor((imageWidth - width) / 2), footerY + index * 18);
  });

  return sharp(image.data, {
    raw: {
      width: image.width,
      height: image.height,
      channels: 4,
    },
  }).png().toBuffer();
}

function parseOnlinePlayers(data: ApiPlayersResponse): OnlinePlayers | null {
  if (!Array.isArray(data.players)) return null;

  const players = data.players
    .map(parseOnlinePlayer)
    .filter((player): player is OnlinePlayer => player !== null);

  const count = typeof data.count === "number" && Number.isFinite(data.count)
    ? data.count
    : players.length;

  return { count, players };
}

function parseOnlinePlayer(raw: unknown): OnlinePlayer | null {
  if (!raw || typeof raw !== "object") return null;
  const player = raw as ApiPlayer;
  if (typeof player.username !== "string" || player.username.length === 0) return null;
  if (typeof player.uuid !== "string" || player.uuid.length === 0) return null;

  return {
    username: player.username,
    uuid: player.uuid,
    nickname: typeof player.nickname === "string" ? player.nickname : null,
    nickname_raw: typeof player.nickname_raw === "string" ? player.nickname_raw : null,
    ping: typeof player.ping === "number" && Number.isFinite(player.ping) ? player.ping : null,
    server: typeof player.server === "string" && player.server.length > 0 ? player.server : null,
  };
}

async function loadRawImage(filePath: string): Promise<RawImage> {
  const { data, info } = await sharp(filePath)
    .ensureAlpha()
    .raw()
    .toBuffer({ resolveWithObject: true });
  return { data, width: info.width, height: info.height };
}

async function decodeRawPng(buffer: Buffer, width: number, height: number): Promise<RawImage> {
  const { data, info } = await sharp(buffer)
    .ensureAlpha()
    .resize(width, height, { fit: "fill", kernel: "nearest" })
    .raw()
    .toBuffer({ resolveWithObject: true });
  return { data, width: info.width, height: info.height };
}

async function getFontContext(): Promise<FontContext> {
  if (fontContext) return fontContext;

  fontContext = Promise.all([fontTexture, nonlatinFontTexture]).then(([ascii, nonlatin]) => {
    const glyphs = new Map<number, Glyph>();

    function addGlyph(code: number, texture: Glyph["texture"], source: RawImage, column: number, row: number) {
      const sx = column * 8;
      const sy = row * 8;
      const width = scanGlyphWidth(source, sx, sy, 8, 8);
      if (width) glyphs.set(code, { texture, sx, sy, width, height: 8, advance: Math.min(8, width + 1) });
    }

    for (let code = 0; code < 256; code++) {
      if (code !== 32) addGlyph(code, "ascii", ascii, code % 16, Math.floor(code / 16));
    }
    for (const [code, [column, row]] of NONLATIN_GLYPHS) {
      addGlyph(code, "nonlatin", nonlatin, column, row);
    }

    return {
      textures: { ascii, nonlatin },
      glyphs,
    };
  });

  return fontContext;
}

function scanGlyphWidth(source: RawImage, sx: number, sy: number, width: number, height: number) {
  for (let x = width - 1; x >= 0; x--) {
    for (let y = 0; y < height; y++) {
      const index = ((sy + y) * source.width + sx + x) * 4 + 3;
      if (source.data[index] > 0) return x + 1;
    }
  }
  return 0;
}

function createImage(width: number, height: number, color: Rgba): RawImage {
  const pixel = Buffer.from([color.r, color.g, color.b, color.a]);
  return { data: Buffer.alloc(width * height * 4, pixel), width, height };
}

function drawRect(dest: RawImage, x: number, y: number, width: number, height: number, color: Rgba) {
  const left = Math.max(0, x);
  const right = Math.min(dest.width, x + width);
  if (left >= right) return;
  const pixel = Buffer.from([color.r, color.g, color.b, color.a]);
  for (let row = Math.max(0, y); row < Math.min(y + height, dest.height); row++) {
    const offset = row * dest.width;
    dest.data.fill(pixel, (offset + left) * 4, (offset + right) * 4);
  }
}

function drawText(
  dest: RawImage,
  font: FontContext,
  segments: TextSegment[],
  x: number,
  y: number,
) {
  drawTextPass(dest, font, shadowSegments(segments), x + 2, y + 2);
  drawTextPass(dest, font, segments, x, y);
}

function drawTextPass(
  dest: RawImage,
  font: FontContext,
  segments: TextSegment[],
  x: number,
  y: number,
) {
  let cursor = x;
  for (const segment of segments) {
    const startX = cursor;
    const color = parseHex(segment.color);
    for (const char of segment.text) {
      const code = char.codePointAt(0)!;
      if (code !== 32) drawGlyph(dest, font, code, cursor, y, color, segment.bold, segment.italic);
      cursor += getCharacterAdvance(font, code, segment.bold) * SCALE;
    }
    if (segment.strikethrough && cursor > startX) {
      drawRect(dest, startX, y + 7, cursor - startX, 2, color);
    }
    if (segment.underline && cursor > startX) {
      drawRect(dest, startX, y + 8 * SCALE - 2, cursor - startX, SCALE, color);
    }
  }
}

function drawGlyph(
  dest: RawImage,
  font: FontContext,
  code: number,
  x: number,
  y: number,
  color: Rgba,
  bold: boolean,
  italic: boolean,
) {
  const glyph = font.glyphs.get(code) ?? font.glyphs.get(63);
  if (!glyph) return;

  const options = {
    sx: glyph.sx,
    sy: glyph.sy,
    width: glyph.width,
    height: glyph.height,
    scale: SCALE,
    tint: color,
    italic,
  };
  drawImage(dest, font.textures[glyph.texture], x, y, options);
  if (bold) drawImage(dest, font.textures[glyph.texture], x + SCALE, y, options);
}

function getCharacterAdvance(font: FontContext, code: number, bold = false) {
  const advance = code === 32
    ? 4
    : font.glyphs.get(code)?.advance ?? font.glyphs.get(63)?.advance ?? 4;
  return advance + (bold ? 1 : 0);
}

function drawAvatar(dest: RawImage, avatar: RawImage | null, x: number, y: number) {
  if (avatar) {
    drawImage(dest, avatar, x, y, { width: 16, height: 16 });
    return;
  }

  drawRect(dest, x, y, 16, 16, parseHex("#6b4f3a"));
  drawRect(dest, x + 3, y + 4, 3, 3, parseHex("#101010"));
  drawRect(dest, x + 10, y + 4, 3, 3, parseHex("#101010"));
  drawRect(dest, x + 5, y + 10, 6, 2, parseHex("#2f1f17"));
}

const PING_LIMITS = [0, 150, 300, 600, 1000];

function drawPing(
  dest: RawImage,
  pings: RawImage[],
  ping: number,
  x: number,
  y: number,
) {
  const level = PING_LIMITS.findIndex(limit => ping < limit);
  const texture = pings[level < 0 ? PING_LIMITS.length : level];
  drawImage(dest, texture, x, y, { width: 10, height: 8, scale: SCALE });
}

interface DrawImageOptions {
  sx?: number;
  sy?: number;
  width?: number;
  height?: number;
  scale?: number;
  tint?: Rgba;
  italic?: boolean;
}

function drawImage(
  dest: RawImage,
  source: RawImage,
  x: number,
  y: number,
  options: DrawImageOptions = {},
) {
  const sx = options.sx ?? 0;
  const sy = options.sy ?? 0;
  const width = options.width ?? source.width;
  const height = options.height ?? source.height;
  const scale = options.scale ?? 1;

  for (let iy = 0; iy < height * scale; iy++) {
    const py = y + iy;
    if (py < 0 || py >= dest.height) continue;
    const sourceY = sy + Math.floor(iy / scale);
    if (sourceY < 0 || sourceY >= source.height) continue;
    const italicOffset = options.italic ? Math.round(((height * scale - 1 - iy) * 4) / 14) : 0;
    for (let ix = 0; ix < width * scale; ix++) {
      const px = x + ix + italicOffset;
      if (px < 0 || px >= dest.width) continue;
      const sourceX = sx + Math.floor(ix / scale);
      if (sourceX < 0 || sourceX >= source.width) continue;
      const sourceIndex = (sourceY * source.width + sourceX) * 4;
      const alpha = source.data[sourceIndex + 3];
      if (alpha === 0) continue;
      const color = options.tint
        ? { ...options.tint, a: Math.round((alpha / 255) * options.tint.a) }
        : {
          r: source.data[sourceIndex],
          g: source.data[sourceIndex + 1],
          b: source.data[sourceIndex + 2],
          a: alpha,
        };
      blendPixel(dest, px, py, color);
    }
  }
}

async function fetchAvatar(uuid: string, shouldFetch: boolean): Promise<RawImage | null> {
  if (!shouldFetch) return null;
  if (avatarCache.has(uuid)) return avatarCache.get(uuid) ?? null;

  try {
    const res = await fetchWithTimeout(`https://api.crabstudios.net/v1/renders/${encodeURIComponent(uuid)}/avatar?size=16`, {}, AVATAR_FETCH_TIMEOUT_MS);
    if (!res.ok) {
      avatarCache.set(uuid, null);
      return null;
    }

    const avatar = await decodeRawPng(Buffer.from(await res.arrayBuffer()), 16, 16);
    avatarCache.set(uuid, avatar);
    return avatar;
  } catch {
    avatarCache.set(uuid, null);
    return null;
  }
}

const DEFAULT_STYLE = {
  color: "#ffffff",
  bold: false,
  underline: false,
  strikethrough: false,
  italic: false,
};
type TextStyle = typeof DEFAULT_STYLE;
type Gradient = { colors: Rgba[]; total: number; index: number };
const DECORATIONS: Record<string, Exclude<keyof TextStyle, "color">> = {
  l: "bold", m: "strikethrough", n: "underline", o: "italic",
};

export function parseMinecraftText(raw: string): TextSegment[] {
  const segments: TextSegment[] = [];
  parseText(raw, DEFAULT_STYLE, segments);
  return segments.length ? segments : [{ text: "", ...DEFAULT_STYLE }];
}

// Count and render with the same scanner. A gradient needs the number of visible
// code points before applying its colours, including nested formatting.
function parseText(raw: string, base: TextStyle, segments?: TextSegment[], gradient?: Gradient): number {
  let style = { ...base };
  let count = 0;
  for (let i = 0; i < raw.length;) {
    if (raw[i] === "<") {
      const tag = readGradientTag(raw, i);
      if (tag) {
        const total = parseText(tag.inner, style);
        if (segments) parseText(tag.inner, style, segments, { colors: tag.colors, total, index: 0 });
        count += total;
        i = tag.end;
        continue;
      }

      const format = raw.slice(i, i + 11).match(/^<(#[a-f0-9]{6}|reset|\/gradient)>/i);
      if (format) {
        const token = format[1].toLowerCase();
        if (token === "reset") style = { ...DEFAULT_STYLE };
        if (token.startsWith("#")) style.color = token;
        i += format[0].length;
        continue;
      }
    }

    if (raw[i] === "&" || raw[i] === "§") {
      // In the expanded hex form, every digit must have the same marker as x.
      const token = raw.slice(i, i + 14).match(/^(?:&#[0-9a-f]{6}|([&§])x(?:\1[0-9a-f]){6}|[&§][0-9a-flmnor])/i)?.[0];
      if (token) {
        const code = token[1].toLowerCase();
        const decoration = DECORATIONS[code];
        if (decoration) style[decoration] = true;
        else {
          const color = token.length > 2
            ? `#${token.slice(2).replace(/[&§]/g, "").toLowerCase()}`
            : LEGACY_COLORS[code] ?? DEFAULT_STYLE.color;
          style = { ...DEFAULT_STYLE, color };
        }
        i += token.length;
        continue;
      }
    }

    const char = String.fromCodePoint(raw.codePointAt(i)!);
    if (segments) {
      const color = gradient ? gradientColor(gradient.colors, gradient.index++, gradient.total) : style.color;
      appendTextSegment(segments, char, { ...style, color });
    }
    count++;
    i += char.length;
  }
  return count;
}

function readGradientTag(raw: string, index: number) {
  if (raw.slice(index, index + 10).toLowerCase() !== "<gradient:") return null;
  const tagEnd = raw.indexOf(">", index);
  if (tagEnd < 0) return null;
  const colors = raw.slice(index + 10, tagEnd).split(":")
    .map(normalizeHex).filter(color => color !== null).map(parseHex);
  if (colors.length < 2) return null;

  const lower = raw.toLowerCase();
  const close = lower.indexOf("</gradient>", tagEnd + 1);
  if (close !== -1) return { colors, inner: raw.slice(tagEnd + 1, close), end: close + 11 };
  const reset = lower.indexOf("<reset>", tagEnd + 1);
  const end = reset < 0 ? raw.length : reset;
  return { colors, inner: raw.slice(tagEnd + 1, end), end };
}

function appendTextSegment(
  segments: TextSegment[],
  text: string,
  style: Omit<TextSegment, "text">,
) {
  const last = segments[segments.length - 1];
  if (
    last &&
    last.color === style.color &&
    last.bold === style.bold &&
    last.underline === style.underline &&
    last.strikethrough === style.strikethrough &&
    last.italic === style.italic
  ) {
    last.text += text;
    return;
  }

  segments.push({ text, ...style });
}

function shadowSegments(segments: TextSegment[]): TextSegment[] {
  return segments.map((segment) => ({ ...segment, color: shadowColor(segment.color) }));
}

function measureText(segments: TextSegment[], font: FontContext): number {
  let width = 0;
  for (const segment of segments) {
    for (const char of segment.text) {
      const code = char.codePointAt(0)!;
      width += getCharacterAdvance(font, code, segment.bold) * SCALE;
    }
  }
  return width;
}

function gradientColor(colors: Rgba[], index: number, total: number) {
  if (colors.length === 1 || total <= 1) return rgbaToHex(colors[0]);

  const progress = index / (total - 1);
  const scaled = progress * (colors.length - 1);
  const start = Math.min(colors.length - 2, Math.floor(scaled));
  const localProgress = scaled - start;
  const from = colors[start];
  const to = colors[start + 1];

  return rgbaToHex({
    r: Math.round(from.r + (to.r - from.r) * localProgress),
    g: Math.round(from.g + (to.g - from.g) * localProgress),
    b: Math.round(from.b + (to.b - from.b) * localProgress),
    a: 255,
  });
}

function getDecorationLines(count: number, listWidth: number, font: FontContext, seasonName?: string) {
  const footerStatus = `&7&o( ${count} players currently connected )`;
  const titleWidth = measureText(parseMinecraftText(CRABCRAFT_TITLE), font);
  const footerWidth = measureText(parseMinecraftText(footerStatus), font);
  const targetWidth = Math.max(
    listWidth + DECORATION_PADDING,
    footerWidth + DECORATION_PADDING,
    titleWidth + TITLE_MIN_PADDING,
  );
  const headerRuleSpaces = getHeaderRuleSpaceCount(targetWidth, titleWidth, font);
  const footerRuleSpaces = getFooterRuleSpaceCount(targetWidth, font);

  return {
    headerLines: [
      "",
      getHeaderRuleLine(headerRuleSpaces),
      ...(seasonName ? [`&7${seasonName}`] : []),
      "",
    ].map(parseMinecraftText),
    footerLines: [
      "",
      footerStatus,
      "",
      getFooterRuleLine(footerRuleSpaces),
      "",
    ].map(parseMinecraftText),
  };
}

function getHeaderRuleLine(ruleSpaces: number) {
  const rule = " ".repeat(ruleSpaces);
  return `   <gradient:#FFFF55:#FFAA00>&m${rule}</gradient>   ${CRABCRAFT_TITLE}   <gradient:#FFAA00:#FFFF55>&m${rule}<reset>   `;
}

function getFooterRuleLine(ruleSpaces: number) {
  return `   <gradient:#FFFF55:#FFAA00:#FFFF55>&m${" ".repeat(ruleSpaces)}<reset>   `;
}

function getHeaderRuleSpaceCount(targetWidth: number, titleWidth: number, font: FontContext) {
  const spaceWidth = getCharacterAdvance(font, 32) * SCALE;
  const fixedSpaces = 12;
  const availableWidth = targetWidth - titleWidth - fixedSpaces * spaceWidth;
  return Math.max(HEADER_RULE_MIN_SPACES, Math.round(availableWidth / (spaceWidth * 2)));
}

function getFooterRuleSpaceCount(targetWidth: number, font: FontContext) {
  const spaceWidth = getCharacterAdvance(font, 32) * SCALE;
  const fixedSpaces = 6;
  const availableWidth = targetWidth - fixedSpaces * spaceWidth;
  return Math.max(FOOTER_RULE_MIN_SPACES, Math.round(availableWidth / spaceWidth));
}

interface Rgba {
  r: number;
  g: number;
  b: number;
  a: number;
}

function parseHex(hex: string): Rgba {
  const normalized = normalizeHex(hex) ?? "#ffffff";
  return {
    r: parseInt(normalized.slice(1, 3), 16),
    g: parseInt(normalized.slice(3, 5), 16),
    b: parseInt(normalized.slice(5, 7), 16),
    a: 255,
  };
}

function normalizeHex(value: string) {
  const hex = value.startsWith("#") ? value.slice(1) : value;
  return /^[0-9a-fA-F]{6}$/.test(hex) ? `#${hex.toLowerCase()}` : null;
}

function rgbaToHex(color: Rgba) {
  return `#${[color.r, color.g, color.b]
    .map((part) => part.toString(16).padStart(2, "0"))
    .join("")}`;
}

function shadowColor(color: string): string {
  const value = parseHex(color);
  const red = Math.floor(value.r * CHAT_COLOR_BACKGROUND_FACTOR);
  const green = Math.floor(value.g * CHAT_COLOR_BACKGROUND_FACTOR);
  const blue = Math.floor(value.b * CHAT_COLOR_BACKGROUND_FACTOR);
  return `#${[red, green, blue].map((part) => part.toString(16).padStart(2, "0")).join("")}`;
}

function blendPixel(dest: RawImage, x: number, y: number, source: Rgba) {
  const index = (y * dest.width + x) * 4;
  if (source.a >= 255) {
    dest.data[index] = source.r;
    dest.data[index + 1] = source.g;
    dest.data[index + 2] = source.b;
    dest.data[index + 3] = 255;
    return;
  }

  const sourceAlpha = source.a / 255;
  const destAlpha = dest.data[index + 3] / 255;
  const outAlpha = sourceAlpha + destAlpha * (1 - sourceAlpha);
  if (outAlpha <= 0) return;

  dest.data[index] = Math.round((source.r * sourceAlpha + dest.data[index] * destAlpha * (1 - sourceAlpha)) / outAlpha);
  dest.data[index + 1] = Math.round((source.g * sourceAlpha + dest.data[index + 1] * destAlpha * (1 - sourceAlpha)) / outAlpha);
  dest.data[index + 2] = Math.round((source.b * sourceAlpha + dest.data[index + 2] * destAlpha * (1 - sourceAlpha)) / outAlpha);
  dest.data[index + 3] = Math.round(outAlpha * 255);
}
