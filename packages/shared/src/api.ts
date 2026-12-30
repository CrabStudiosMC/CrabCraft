export function crabcraftApiBaseUrl(value: string | undefined): string {
  const url = URL.parse(value?.trim() || "https://api.crabcraft.net");
  if (
    !url || !["http:", "https:"].includes(url.protocol) ||
    url.username || url.password || url.search || url.hash
  ) {
    throw new Error("CRABCRAFT_API_URL must be an HTTP or HTTPS base URL without credentials, query or fragment.");
  }
  return url.href.replace(/\/+$/, "");
}
