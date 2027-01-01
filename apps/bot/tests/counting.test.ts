import { expect, mock, test } from "bun:test";

mock.module("../src/utils/openai.js", () => ({
  extractNumberFromImage: mock(),
  transcribeAudio: mock(),
}));
const { parseNumberFromText: parse } = await import("../src/utils/counting.js");

test("counting respects operator precedence, grouping and right-associative powers", () => {
  for (const [input, expected] of [
    ["0", 0], ["0027", 27], ["1+2*3", 7], ["(1+2)*3", 9],
    ["20/5/2", 2], ["11-4-2", 5], ["2^3**2", 512], ["2**-2*4", 1],
    ["-2^2+5", 1], ["(-2)^2", 4], ["--2", 2], [".5+1.5", 2],
    ["max(1,2,min(6,7),pow(2,2))", 6], ["abs(3+4*i)", 5],
    ["√(-1)*-i", 1], ["round(π)+floor(τ)+ceil(φ)", 11],
    ["log2(8)+log10(100)+log(e)", 6], ["cbrt(-8)+exp(0)+3", 2],
    ["0xA+0B11+0o7", 20], ["2x4 + 1 more", 9], ["6+1!", 7],
  ] as const) expect(parse(input)).toBe(expected);
});

test("counting retains other notations and numeric prefixes", () => {
  for (const [input, expected] of [
    ["１２", 12], ["١٢٣", 123], ["1️⃣:two:", 12], ["🔟", 10],
    ["XIV", 14], ["V\u0305I", 5001], ["||||", 4], ["42, hello", 42],
    ["10.25", 10], ["42! wow", 42], ["0! Nice", 0],
  ] as const) expect(parse(input)).toBe(expected);
});

test("malformed and non-integer expressions fail without throwing", () => {
  for (const input of [
    "sqrt()", "pow(4)", "round()", "log()", "max(1,)", "constructor(1)",
    "hasOwnProperty", "1+(", "2*/3", "1/0", "1/3", "sqrt(-1)", "-1",
    "(3.4.5)", "foo(2)", "min()", "IIII", "|", "1+".repeat(100) + "1",
  ]) expect(parse(input)).toBeNull();
});
