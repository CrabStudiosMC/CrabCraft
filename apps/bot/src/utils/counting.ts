import { type Message, type PartialMessage } from "discord.js";
import { extractNumberFromImage, transcribeAudio } from "./openai.js";

const VOICE_MAX_DURATION_SECONDS = 10;
const MAX_VOICE_BYTES = 2 * 1024 * 1024;
const MAX_IMAGE_BYTES = 8 * 1024 * 1024;
const MEDIA_PARSE_COOLDOWN_MS = 10_000;
const lastMediaParseByUser = new Map<string, number>();

const SPOKEN_SMALL: Readonly<Record<string, number>> = Object.freeze({
  zero: 0, one: 1, two: 2, three: 3, four: 4, five: 5,
  six: 6, seven: 7, eight: 8, nine: 9, ten: 10,
  eleven: 11, twelve: 12, thirteen: 13, fourteen: 14, fifteen: 15,
  sixteen: 16, seventeen: 17, eighteen: 18, nineteen: 19,
  twenty: 20, thirty: 30, forty: 40, fifty: 50,
  sixty: 60, seventy: 70, eighty: 80, ninety: 90,
});
const SPOKEN_MULT: Readonly<Record<string, number>> = Object.freeze({
  hundred: 100,
  thousand: 1000,
  million: 1_000_000,
  billion: 1_000_000_000,
});

function parseSpokenNumber(text: string): number | null {
  const words = text.toLowerCase().match(/[a-z]+/g)?.filter((word) => word !== "and");
  if (!words?.length) return null;

  let total = 0;
  let current = 0;
  for (const w of words) {
    if (Object.hasOwn(SPOKEN_SMALL, w)) {
      current += SPOKEN_SMALL[w];
    } else {
      if (!Object.hasOwn(SPOKEN_MULT, w)) return null;
      const m = SPOKEN_MULT[w];
      if (m === 100) {
        current = Math.max(current, 1) * 100;
      } else {
        total += Math.max(current, 1) * m;
        current = 0;
      }
    }
  }
  total += current;
  return total > 0 || words[0] === "zero" ? total : null;
}

type Complex = { re: number; im: number };
type MathFn = (...args: Complex[]) => Complex;

const NAN_COMPLEX: Complex = { re: NaN, im: NaN };

function cReal(n: number): Complex {
  return { re: n, im: 0 };
}

function cAdd(a: Complex, b: Complex): Complex {
  return { re: a.re + b.re, im: a.im + b.im };
}

function cSub(a: Complex, b: Complex): Complex {
  return { re: a.re - b.re, im: a.im - b.im };
}

function cMul(a: Complex, b: Complex): Complex {
  return {
    re: a.re * b.re - a.im * b.im,
    im: a.re * b.im + a.im * b.re,
  };
}

function cDiv(a: Complex, b: Complex): Complex {
  const d = b.re * b.re + b.im * b.im;
  if (d === 0) return NAN_COMPLEX;
  return {
    re: (a.re * b.re + a.im * b.im) / d,
    im: (a.im * b.re - a.re * b.im) / d,
  };
}

function cNeg(a: Complex): Complex {
  return { re: -a.re, im: -a.im };
}

function cAbs(a: Complex): number {
  return Math.hypot(a.re, a.im);
}

function cExp(a: Complex): Complex {
  const r = Math.exp(a.re);
  return { re: r * Math.cos(a.im), im: r * Math.sin(a.im) };
}

function cLog(a: Complex): Complex {
  const r = cAbs(a);
  if (r === 0) return NAN_COMPLEX;
  return { re: Math.log(r), im: Math.atan2(a.im, a.re) };
}

function cPow(base: Complex, exp: Complex): Complex {
  if (base.re === 0 && base.im === 0) {
    if (exp.im === 0 && exp.re > 0) return cReal(0);
    if (exp.re === 0 && exp.im === 0) return cReal(1);
    return NAN_COMPLEX;
  }
  if (base.im === 0 && exp.im === 0 && (base.re > 0 || Number.isInteger(exp.re))) {
    return cReal(Math.pow(base.re, exp.re));
  }
  return cExp(cMul(exp, cLog(base)));
}

function cSqrt(a: Complex): Complex {
  if (a.im === 0) {
    if (a.re >= 0) return cReal(Math.sqrt(a.re));
    return { re: 0, im: Math.sqrt(-a.re) };
  }
  const r = cAbs(a);
  return {
    re: Math.sqrt((r + a.re) / 2),
    im: Math.sign(a.im) * Math.sqrt((r - a.re) / 2),
  };
}

function cCbrt(a: Complex): Complex {
  if (a.im === 0) return cReal(Math.cbrt(a.re));
  return cPow(a, cReal(1 / 3));
}

const IM_TOLERANCE = 1e-9;
const isReal = (a: Complex): boolean => Math.abs(a.im) < IM_TOLERANCE;

const MATH_CONSTANTS: Readonly<Record<string, Complex>> = Object.freeze({
  PI: cReal(Math.PI),
  TAU: cReal(Math.PI * 2),
  E: cReal(Math.E),
  PHI: cReal((1 + Math.sqrt(5)) / 2),
  i: { re: 0, im: 1 },
  I: { re: 0, im: 1 },
});

const MATH_FUNCTIONS: Readonly<Record<string, MathFn>> = Object.freeze({
  sqrt: cSqrt,
  cbrt: cCbrt,
  abs: (a) => cReal(cAbs(a)),
  floor: (a) => (isReal(a) ? cReal(Math.floor(a.re)) : NAN_COMPLEX),
  ceil: (a) => (isReal(a) ? cReal(Math.ceil(a.re)) : NAN_COMPLEX),
  round: (a) => (isReal(a) ? cReal(Math.round(a.re)) : NAN_COMPLEX),
  pow: cPow,
  min: (...args) => {
    if (args.some((a) => !isReal(a))) return NAN_COMPLEX;
    return cReal(Math.min(...args.map((a) => a.re)));
  },
  max: (...args) => {
    if (args.some((a) => !isReal(a))) return NAN_COMPLEX;
    return cReal(Math.max(...args.map((a) => a.re)));
  },
  log: cLog,
  log2: (a) => cDiv(cLog(a), cReal(Math.LN2)),
  log10: (a) => cDiv(cLog(a), cReal(Math.LN10)),
  exp: cExp,
});

const MAX_EXPR_LENGTH = 200;
const INTEGER_TOLERANCE = 1e-9;

const POWER = 3;
const OPERATORS = new Map([
  ["+", { precedence: 1, apply: cAdd }],
  ["-", { precedence: 1, apply: cSub }],
  ["*", { precedence: 2, apply: cMul }],
  ["/", { precedence: 2, apply: cDiv }],
  ["**", { precedence: POWER, apply: cPow }],
]);

// Evaluate while parsing. Keep every non-whitespace character, including
// malformed tokens, so an invalid expression cannot turn into a valid one.
function evaluate(input: string): Complex | null {
  const tokens = input.match(/\d+\.?\d*|\.\d+|[a-zA-Z_]\w*|\*\*|[^ \t\r\n]/g) ?? [];
  let pos = 0;

  function operand(): Complex | null {
    const token = tokens[pos++];
    if (!token) return null;
    if (token === "+" || token === "-") {
      const value = expression(POWER); // -2**2 means -(2**2)
      return token === "-" && value ? cNeg(value) : value;
    }
    if (token === "(") {
      const value = expression();
      return tokens[pos++] === ")" ? value : null;
    }
    if (Object.hasOwn(MATH_CONSTANTS, token)) return MATH_CONSTANTS[token];
    if (!Object.hasOwn(MATH_FUNCTIONS, token)) {
      const n = Number.parseFloat(token);
      return Number.isFinite(n) ? cReal(n) : null;
    }
    if (tokens[pos++] !== "(") return null;
    const fn = MATH_FUNCTIONS[token];
    const args: Complex[] = [];
    if (tokens[pos] !== ")") {
      for (;;) {
        const arg = expression();
        if (!arg) return null;
        args.push(arg);
        if (tokens[pos] !== ",") break;
        pos++;
      }
    }
    if (tokens[pos++] !== ")" || args.length < fn.length) return null;
    return fn(...args);
  }

  function expression(minPrecedence = 1): Complex | null {
    let left = operand();
    if (!left) return null;
    for (;;) {
      const op = OPERATORS.get(tokens[pos]);
      if (!op || op.precedence < minPrecedence) return left;
      pos++;
      // Only exponentiation associates to the right.
      const right = expression(op.precedence === POWER ? POWER : op.precedence + 1);
      if (!right) return null;
      left = op.apply(left, right);
    }
  }

  const result = expression();
  return pos === tokens.length ? result : null;
}

const DIGIT_BASES: readonly number[] = Object.freeze([
  0x30, 0x660, 0x6f0, 0x7c0, 0x966, 0x9e6, 0xa66, 0xae6, 0xb66, 0xbe6,
  0xc66, 0xce6, 0xd66, 0xde6, 0xe50, 0xed0, 0xf20, 0x1040, 0x1090, 0x17e0,
  0x1810, 0x1946, 0x19d0, 0x1a80, 0x1a90, 0x1b50, 0x1bb0, 0x1c40, 0x1c50,
  0xa620, 0xa8d0, 0xa900, 0xa9d0, 0xa9f0, 0xaa50, 0xabf0, 0xff10,
  0x104a0, 0x10d30, 0x11066, 0x110f0, 0x11136, 0x111d0, 0x112f0, 0x11450,
  0x114d0, 0x11650, 0x116c0, 0x11730, 0x118e0, 0x11c50, 0x11d50, 0x11da0,
  0x11f50, 0x16a60, 0x16ac0, 0x16b50,
  0x1d7ce, 0x1d7d8, 0x1d7e2, 0x1d7ec, 0x1d7f6,
  0x1e140, 0x1e2f0, 0x1e4f0, 0x1e950, 0x1fbf0,
]);

const digitValues = new Map<string, string>();
for (const base of DIGIT_BASES) {
  for (let digit = 0; digit < 10; digit++) {
    digitValues.set(String.fromCodePoint(base + digit), String(digit));
  }
}

const SHORTCODE_DIGITS = Object.entries({
  ":zero:": "0",
  ":one:": "1",
  ":two:": "2",
  ":three:": "3",
  ":four:": "4",
  ":five:": "5",
  ":six:": "6",
  ":seven:": "7",
  ":eight:": "8",
  ":nine:": "9",
  ":keycap_ten:": "10",
});

function normalizeInputDigits(text: string): string {
  if (!/\P{ASCII}|:/u.test(text)) return text;
  let normalized = text.replace(/\u{1F51F}/gu, "10").replace(/\uFE0F\u20E3/g, "");
  for (const [code, digit] of SHORTCODE_DIGITS) {
    normalized = normalized.replaceAll(code, digit);
  }
  return normalized.replace(/\P{ASCII}/gu, (c) => digitValues.get(c) ?? c);
}

const ROMAN_VALUES: Readonly<Record<string, number>> = Object.freeze({
  M: 1000, D: 500, C: 100, L: 50, X: 10, V: 5, I: 1,
});

// Largest value expressible with a single vinculum: 3,999 thousands + 999.
const MAX_ROMAN_VALUE = 3_999_999;
// Bound the scanned run so a pathological message can't blow up parsing.
const MAX_ROMAN_RUN = 4096;

function toRoman(n: number): string {
  const pairs: ReadonlyArray<readonly [number, string]> = [
    [1000, "M"], [900, "CM"], [500, "D"], [400, "CD"],
    [100, "C"], [90, "XC"], [50, "L"], [40, "XL"],
    [10, "X"], [9, "IX"], [5, "V"], [4, "IV"], [1, "I"],
  ];
  let s = "";
  for (const [v, sym] of pairs) {
    while (n >= v) {
      s += sym;
      n -= v;
    }
  }
  return s;
}

function parseRoman(text: string): number | null {
  const prefix = text.slice(0, MAX_ROMAN_RUN + 1)
    .toUpperCase()
    .match(/^[\u0304\u0305MDCLXVI]+(?=$|[\s!?.,])/)?.[0];
  if (!prefix || prefix.length > MAX_ROMAN_RUN) return null;
  // A macron or overline multiplies the preceding symbol by 1,000.
  const numeral = prefix.replace(/[\u0304\u0305]+/g, "\u0305");
  let total = 0;
  let previous = 0;
  for (let i = numeral.length - 1; i >= 0; i--) {
    const barred = numeral[i] === "\u0305";
    if (barred) i--;
    if (i < 0) return null;
    const value = ROMAN_VALUES[numeral[i]] * (barred ? 1000 : 1);
    total += value < previous ? -value : value;
    previous = value;
  }
  if (total <= 0 || total > MAX_ROMAN_VALUE) return null;

  // Require canonical spelling. Thousands can use repeated M's or a barred
  // numeral, in which case only the 0-999 remainder is unbarred.
  const canonical = numeral.includes("\u0305")
    ? toRoman(Math.floor(total / 1000)).replace(/./g, "$&\u0305") + toRoman(total % 1000)
    : toRoman(total);
  return numeral === canonical ? total : null;
}

function parseTally(text: string): number | null {
  let count = 0;
  for (const c of text) {
    if (c === "|" || c === "\u{1D377}") {
      count += 1;
    } else if (c === "\u{1D378}") {
      count += 5;
    } else if (c === " " || c === "\t" || c === "\n" || c === "\r") {
      continue;
    } else {
      return null;
    }
  }
  return count >= 2 ? count : null;
}

export function parseNumberFromText(content: string): number | null {
  const trimmed = normalizeInputDigits(content.trim());
  if (!trimmed) return null;

  if (!/^\d+$/.test(trimmed)) {
    const value = parseMathExpression(trimmed) ?? parseRoman(trimmed) ?? parseTally(trimmed);
    if (value !== null) return value;
  }
  const numMatch = trimmed.match(/^(\d+)(?:$|[\s!?.,])/);
  if (!numMatch) return null;
  const n = parseInt(numMatch[1], 10);
  return Number.isFinite(n) ? n : null;
}

function parseMathExpression(text: string): number | null {
  const exprMatch = text.match(/^[\d+\-*/().,\s^_a-zA-Zπτφ√]+/u);
  if (!exprMatch) return null;
  if (exprMatch[0].length > MAX_EXPR_LENGTH) return null;

  let chunk = exprMatch[0].trimEnd();
  while (chunk) {
    const result = tryEvalMath(chunk);
    if (result !== null) return result;
    const cut = chunk.search(/\s+\S*$/);
    if (cut === -1) return null;
    chunk = chunk.slice(0, cut);
  }
  return null;
}

function tryEvalMath(raw: string): number | null {
  const normalized = raw
    .replace(/\b0(?:x[0-9a-f]+|b[01]+|o[0-7]+)\b/gi, (literal) => String(Number(literal)))
    .replace(/π/g, "PI")
    .replace(/τ/g, "TAU")
    .replace(/φ/g, "PHI")
    .replace(/√/g, "sqrt")
    .replace(/\bpi\b/g, "PI")
    .replace(/\btau\b/g, "TAU")
    .replace(/\bphi\b/g, "PHI")
    .replace(/\be\b/g, "E")
    .replace(/(?<![A-Za-z_])[xX](?![A-Za-z_])/g, "*")
    .replace(/\^/g, "**");

  const result = evaluate(normalized);
  if (
    result === null ||
    !Number.isFinite(result.re) ||
    !Number.isFinite(result.im)
  ) {
    return null;
  }
  if (Math.abs(result.im) > IM_TOLERANCE) return null;

  const rounded = Math.round(result.re);
  if (Math.abs(result.re - rounded) > INTEGER_TOLERANCE) return null;
  if (rounded < 0 || rounded > Number.MAX_SAFE_INTEGER) return null;
  return rounded;
}

function findImageUrl(message: Message | PartialMessage): string | null {
  const att = message.attachments?.find((a) => {
    if (a.size > MAX_IMAGE_BYTES) return false;
    if (a.contentType?.startsWith("image/")) return true;
    return /\.(png|jpe?g|gif|webp)$/i.test(a.url);
  });
  if (att) return att.url;

  for (const embed of message.embeds ?? []) {
    const url = embed.image?.url ?? embed.thumbnail?.url;
    if (url && isDiscordMediaUrl(url)) return url;
  }
  return null;
}

function findVoiceUrl(message: Message | PartialMessage): string | null {
  const att = message.attachments?.find((a) => {
    if (a.size > MAX_VOICE_BYTES) return false;
    if (!a.contentType?.startsWith("audio/")) return false;
    const duration = (a as { duration?: number }).duration;
    if (typeof duration !== "number" || !Number.isFinite(duration)) return false;
    return duration > 0 && duration <= VOICE_MAX_DURATION_SECONDS;
  });
  return att?.url ?? null;
}

function isDiscordMediaUrl(value: string): boolean {
  try {
    const host = new URL(value).hostname.toLowerCase();
    return host === "cdn.discordapp.com" || host === "media.discordapp.net";
  } catch {
    return false;
  }
}

function claimMediaParse(userId: string | undefined): boolean {
  if (!userId) return false;
  const now = Date.now();
  const last = lastMediaParseByUser.get(userId) ?? 0;
  if (now - last < MEDIA_PARSE_COOLDOWN_MS) return false;
  lastMediaParseByUser.set(userId, now);
  if (lastMediaParseByUser.size > 10_000) {
    for (const [id, timestamp] of lastMediaParseByUser) {
      if (now - timestamp >= MEDIA_PARSE_COOLDOWN_MS) {
        lastMediaParseByUser.delete(id);
      }
    }
  }
  return true;
}

async function parseNumberFromVoice(
  message: Message | PartialMessage,
): Promise<number | null> {
  const url = findVoiceUrl(message);
  if (!url) return null;
  const transcript = await transcribeAudio(url);
  if (!transcript) return null;
  const direct = parseNumberFromText(transcript);
  if (direct !== null) return direct;
  return parseSpokenNumber(transcript);
}

export async function parseNumberFromMessage(
  message: Message | PartialMessage,
): Promise<number | null> {
  const text = parseNumberFromText(message.content ?? "");
  if (text !== null) return text;

  if (!findVoiceUrl(message) && !findImageUrl(message)) return null;
  if (!claimMediaParse(message.author?.id)) return null;

  const voice = await parseNumberFromVoice(message);
  if (voice !== null) return voice;

  const url = findImageUrl(message);
  if (!url) return null;
  return await extractNumberFromImage(url);
}
