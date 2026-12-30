// Gallery season numbers are positive PostgreSQL integers.
export function isSeasonNumber(value: string): boolean {
  return /^[1-9]\d*$/.test(value) && Number(value) <= 2_147_483_647;
}

// Keep historical database IDs intact while using numeric gallery paths.
export function seasonNumber(id: string): number | null {
  const number = /^(?:s(?:eason[-_ ]?)?)?(\d+)$/i.exec(id)?.[1];
  return number && isSeasonNumber(number) ? Number(number) : null;
}

export function compareSeasons(a: { id: string }, b: { id: string }): number {
  return (seasonNumber(a.id) ?? Infinity) - (seasonNumber(b.id) ?? Infinity)
    || a.id.localeCompare(b.id, "en-GB", { numeric: true });
}
