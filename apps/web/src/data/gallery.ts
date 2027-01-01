export type {
  GalleryFilterTag,
  GalleryImage,
  GalleryPost,
  GalleryPostLink,
  GalleryPlayerFilterOption,
  GalleryReaction,
  GalleryTag,
} from "@crabcraft/db/queries/web";

interface GalleryHrefOptions {
  season: number | null;
  tag: string | null;
  player?: string | null;
  page?: number;
}

function isAsciiControl(char: string) {
  const code = char.charCodeAt(0);
  return code < 32 || code === 127;
}

function galleryParam(value: string | undefined, max: number) {
  const text = value?.trim();
  return !text || text.length > max || [...text].some(isAsciiControl) ? null : text;
}

export function normaliseGalleryTagKey(name: string) {
  return name.trim().toLocaleLowerCase("en-GB");
}

export const parseGalleryTagParam = (value: string | undefined) => galleryParam(value, 100);
export const parseGalleryPlayerParam = (value: string | undefined) => galleryParam(value, 32);

export function galleryHref({
  season,
  tag,
  player,
  page = 1,
}: GalleryHrefOptions) {
  const params = new URLSearchParams();
  if (season !== null) params.set("season", String(season));
  if (tag !== null) params.set("tag", tag);
  if (player) params.set("player", player);
  if (page > 1) params.set("page", String(page));
  const query = params.toString();
  return query ? `/gallery?${query}` : "/gallery";
}

const londonDate = { day: "numeric", year: "numeric", timeZone: "Europe/London" } as const;
const shortDate = new Intl.DateTimeFormat("en-GB", { ...londonDate, month: "short" });
const detailedDate = new Intl.DateTimeFormat("en-GB", {
  ...londonDate, month: "long", hour: "2-digit", minute: "2-digit", timeZoneName: "short",
});

export function formatGalleryDate(date: Date | string, includeTime = false) {
  return (includeTime ? detailedDate : shortDate).format(new Date(date));
}
