"use client";

import type { AdminSeason } from "@crabcraft/db/queries/seasons";
import { compareSeasons, seasonNumber } from "@crabcraft/shared/seasons";
import { saveSeasonAction, setCurrentSeasonAction } from "@/app/admin/actions";
import { Button } from "@/components/ui/button";
import { useState, useTransition } from "react";

type DiscordOption = { id: string; name: string };
type Props = {
  seasons: AdminSeason[];
  isAdmin: boolean;
  roles: DiscordOption[] | null;
  channels: DiscordOption[] | null;
};

const field = "mt-1 block w-full rounded-lg border border-[var(--line)] bg-[var(--paper)] px-3 py-2 text-sm font-normal disabled:opacity-60";

function withSaved(options: DiscordOption[] | null, saved: string[]) {
  const available = options ?? [];
  const ids = new Set(available.map(item => item.id));
  return [...saved.filter(id => !ids.has(id)).map(id => ({ id, name: null })), ...available];
}

export default function SeasonsTab({ seasons, isAdmin, roles, channels }: Props) {
  const [editing, setEditing] = useState<AdminSeason | "new" | null>(null);
  const [pending, startTransition] = useTransition();
  const [error, setError] = useState<string | null>(null);
  const ordered = [...seasons].sort((a, b) => Number(b.is_current) - Number(a.is_current) || compareSeasons(b, a));
  const nextNumber = Math.max(0, ...ordered.map(({ id }) => seasonNumber(id) ?? 0)) + 1;
  const linked = new Set(seasons.flatMap(season => season.gallery_channel_ids));
  const roleNames = new Map(roles?.map(role => [role.id, role.name]));
  const channelNames = new Map(channels?.map(channel => [channel.id, channel.name]));
  const canEdit = isAdmin && !editing;

  function edit(target: typeof editing) {
    setEditing(target);
    setError(null);
  }

  function submit(action: () => Promise<{ error: string | null }>) {
    startTransition(async () => {
      const result = await action();
      setError(result.error);
      if (!result.error) setEditing(null);
    });
  }

  const current = editing === "new" ? null : editing;
  function activate(season: AdminSeason) {
    if (window.confirm(`Set ${season.name} as current for applications and Minecraft stats? Stop the old stats publisher first.`)) {
      submit(() => setCurrentSeasonAction(season.id));
    }
  }
  const editor = editing && (
    <SeasonForm
      season={current} nextNumber={nextNumber} roles={roles}
      channels={channels?.filter(({ id }) => !linked.has(id) || current?.gallery_channel_ids.includes(id)) ?? null}
      pending={pending} error={error}
      onSave={(data) => submit(() => saveSeasonAction(data))}
      onCancel={() => edit(null)}
    />
  );

  return (
    <div className="space-y-4">
      <div className="flex items-center justify-between">
        <h2 className="text-xl font-bold">Seasons</h2>
        {canEdit && (
          <Button size="sm" disabled={pending} onClick={() => edit("new")}>New Season</Button>
        )}
      </div>

      {editing === "new" && editor}
      {!editing && error && <p role="alert" className="text-sm text-red-500">{error}</p>}

      {ordered.map((season) => {
        if (current?.id === season.id) return <div key={season.id}>{editor}</div>;
        return (
          <div
            key={season.id}
            className="flex flex-col gap-3 rounded-xl bg-[var(--paper-2)] p-4 sm:flex-row sm:items-center sm:justify-between"
          >
            <div className="min-w-0">
              <div className="flex flex-wrap items-center gap-2">
                <span className="font-semibold">{season.name}</span>
                {season.is_current && (
                  <span className="rounded-full bg-green-500/20 px-2 py-0.5 text-xs font-medium text-green-700 dark:text-green-400">
                    Current
                  </span>
                )}
              </div>
              {(season.start_date || season.end_date) && (
                <p className="mt-1 text-xs opacity-60">
                  {season.start_date ?? "No start"} — {season.end_date ?? "No end"}
                </p>
              )}
              {isAdmin && (
                <p className="mt-1 break-words text-xs opacity-70">
                  {season.discord_role_id ? `@${roleNames.get(season.discord_role_id) ?? season.discord_role_id}` : "No season role"}
                  {" · "}
                  {season.gallery_channel_ids.map((id) => {
                    const name = channelNames.get(id);
                    return name ? `#${name} (${id})` : `#${id}`;
                  }).join(", ") || "No gallery channels"}
                </p>
              )}
            </div>
            {canEdit && (
              <div className="flex gap-2">
                {!season.is_current && (
                  <Button size="sm" variant="outline" disabled={pending} onClick={() => activate(season)}>
                    Set Current
                  </Button>
                )}
                <Button size="sm" variant="ghost" disabled={pending} onClick={() => edit(season)}>Edit</Button>
              </div>
            )}
          </div>
        );
      })}
      {!seasons.length && !editing && <p className="py-8 text-center opacity-40">No seasons created yet</p>}
    </div>
  );
}

function SeasonForm({ season, nextNumber, roles, channels, pending, error, onSave, onCancel }: Pick<Props, "roles" | "channels"> & {
  season: AdminSeason | null;
  nextNumber: number;
  pending: boolean;
  error: string | null;
  onSave: (data: FormData) => void;
  onCancel: () => void;
}) {
  const [id, setId] = useState(season?.id ?? String(nextNumber));
  const [name, setName] = useState(season?.name);
  const [channelSearch, setChannelSearch] = useState("");
  const role = season?.discord_role_id;
  const savedChannels = season?.gallery_channel_ids ?? [];
  const query = channelSearch.trim().toLowerCase();
  const channelOptions = withSaved(channels, savedChannels).map(({ id, name }) => {
    const label = name ? `#${name}` : "Unavailable";
    return { id, label, matches: id.includes(query) || label.toLowerCase().includes(query) };
  });

  const searchable = channels && channelOptions.length > 0;

  return (
    <form
      onSubmit={(event) => {
        event.preventDefault();
        onSave(new FormData(event.currentTarget));
      }}
      className="space-y-4 rounded-xl bg-[var(--paper-2)] p-5"
    >
      <input type="hidden" name="operation" value={season ? "update" : "create"} />
      <h3 className="font-semibold">{season ? `Edit ${season.name}` : "Create Season"}</h3>
      <fieldset disabled={pending} className="grid gap-4 text-xs font-medium sm:grid-cols-2 lg:grid-cols-4">
        <label>
          {season ? "Season ID" : "Season number"}
          <input name="id" required readOnly={!!season} inputMode="numeric" pattern={season ? undefined : "[1-9][0-9]*"}
            value={id} onChange={(event) => setId(event.target.value)} className={`${field} read-only:opacity-60`} />
        </label>
        <label>
          Name
          <input name="name" required value={name ?? `Season ${id}`} onChange={(event) => setName(event.target.value)} className={field} />
        </label>
        {(["start_date", "end_date"] as const).map(key => (
          <label key={key}>
            {key === "start_date" ? "Start date" : "End date"}
            <input name={key} type="date" defaultValue={season?.[key] ?? ""} className={field} />
          </label>
        ))}
        <label className="sm:col-span-2">
          Discord season role
          <select name="discord_role_id" disabled={!roles} defaultValue={role ?? ""} className={field}>
            <option value="">{roles ? "No season role" : "Discord roles unavailable"}</option>
            {withSaved(roles, role ? [role] : []).map((option) => (
              <option key={option.id} value={option.id}>@{option.name ?? `Unavailable (${option.id})`}</option>
            ))}
          </select>
        </label>
        <fieldset disabled={!channels || (!!season && seasonNumber(id) === null)} className="sm:col-span-2">
          <legend>Gallery channels</legend>
          <input type="hidden" name="gallery_channel_ids" value="" />
          {searchable && (
            <input
              type="search"
              aria-label="Search gallery channels by name or ID"
              placeholder="Search by channel name or ID"
              value={channelSearch}
              onChange={(event) => setChannelSearch(event.target.value)}
              onKeyDown={(event) => { if (event.key === "Enter") event.preventDefault(); }}
              className={field}
            />
          )}
          <div className="mt-1 max-h-36 overflow-y-auto rounded-lg border border-[var(--line)] bg-[var(--paper)] px-3 py-2 text-sm font-normal">
            {!searchable && (
              <p className="opacity-60">{channels ? "No available forum or media channels" : "Discord channels unavailable"}</p>
            )}
            {searchable && !channelOptions.some((channel) => channel.matches) && (
              <p role="status" className="opacity-60">No matching channels</p>
            )}
            {/* Keep filtered checkboxes mounted so their values are still submitted. */}
            {channelOptions.map(({ id, label, matches }) => (
              <label key={id} hidden={!matches} className="flex cursor-pointer items-center gap-2 py-1">
                <input type="checkbox" name="gallery_channel_ids" value={id} defaultChecked={savedChannels.includes(id)} className="shrink-0 accent-orange-500" />
                <span className="min-w-0 break-all">
                  {label}
                  <span className="block font-mono text-xs opacity-70">{id}</span>
                </span>
              </label>
            ))}
          </div>
        </fieldset>
      </fieldset>
      {error && <p role="alert" className="text-sm text-red-500">{error}</p>}
      <div className="flex gap-2">
        <Button type="submit" size="sm" disabled={pending}>{pending ? "Saving…" : season ? "Save" : "Create"}</Button>
        <Button type="button" size="sm" variant="ghost" disabled={pending} onClick={onCancel}>Cancel</Button>
      </div>
    </form>
  );
}
