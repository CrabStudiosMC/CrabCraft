"use client";

import { useActionState, useState } from "react";
import type { AdminTag } from "@crabcraft/db/queries/tag-admin";
import { saveTagAction, type TagActionState } from "@/app/admin/tag-actions";
import { Button } from "@/components/ui/button";

const INITIAL_STATE: TagActionState = { status: "idle", message: "" };
const INPUT_CLASS = "w-full rounded-lg border border-[var(--line)] bg-[var(--paper)] px-3 py-2 text-sm";

type GlyphCatalogue = { backend: string; glyph_ids: string[]; stale: boolean };

export function GlyphAvailability({ catalogues, id }: { catalogues: GlyphCatalogue[]; id: string }) {
  return catalogues.map(({ backend, glyph_ids, stale }) => {
    const available = !stale && glyph_ids.includes(id);
    return (
      <span key={backend} className={`rounded-full px-2 py-0.5 text-xs ${available
        ? "bg-green-500/15 text-green-700 dark:text-green-400"
        : "bg-amber-500/15 text-amber-700 dark:text-amber-400"}`}>
        {backend} · {stale ? "Out of date" : available ? "Available" : "Missing"}
      </span>
    );
  });
}

export default function TagDefinitionForm({ tag, roles, catalogues }: {
  tag?: AdminTag;
  roles: { id: string; label: string }[] | null;
  catalogues: GlyphCatalogue[];
}) {
  const initialMethod = tag && !tag.discord_role_id ? "manual" : tag?.role_permanent ? "permanent" : "active";
  const [method, setMethod] = useState(initialMethod);
  const [roleQuery, setRoleQuery] = useState(tag?.discord_role_id ?? "");
  const role = roles?.find((option) => option.id === roleQuery);
  const unchangedRole = tag && method === initialMethod && (method === "manual" || roleQuery === tag.discord_role_id);
  const invalidRole = method !== "manual" && !unchangedRole && !role;
  const [values, setValues] = useState({
    id: tag?.id ?? "",
    name: tag?.name ?? "",
    description: tag?.description ?? "",
    glyph_id: tag?.glyph_id ?? "",
    sort_order: String(tag?.sort_order ?? 0),
    enabled: tag?.enabled ?? true,
  });
  const [state, action, pending] = useActionState(async (previous: TagActionState, formData: FormData) => {
    const result = await saveTagAction(previous, formData);
    if (result.status === "success" && !tag) {
      setValues({ id: "", name: "", description: "", glyph_id: "", sort_order: "0", enabled: true });
      setRoleQuery("");
      setMethod("active");
    }
    return result;
  }, INITIAL_STATE);

  return (
    <form action={action} className="space-y-4">
      <input type="hidden" name="operation" value={tag ? "update" : "create"} />
      {!unchangedRole && <input type="hidden" name="unlock_method" value={method} />}
      {!unchangedRole && method !== "manual" && <input type="hidden" name="discord_role_id" value={role?.id ?? ""} />}
      <fieldset disabled={pending} className="space-y-4 disabled:opacity-60">
        <div className="grid gap-4 sm:grid-cols-2">
          <label className="space-y-1">
            <span className="block text-xs font-medium opacity-70">Unlock method</span>
            <select value={method} onChange={(event) => setMethod(event.target.value)} className={INPUT_CLASS}>
              <option value="active">While holding a Discord role</option>
              <option value="permanent">Permanent from a Discord role</option>
              <option value="manual">Manual grants and events only</option>
            </select>
          </label>
          {method !== "manual" && (
            <label className="min-w-0 space-y-1">
              <span className="block text-xs font-medium opacity-70">Discord role</span>
              <input list="tag-roles" required autoComplete="off" placeholder="Search roles by name or ID" disabled={!roles}
                value={role?.label ?? roleQuery} onChange={(event) => {
                  const value = event.target.value;
                  setRoleQuery(roles?.find((option) => option.label === value)?.id ?? value);
                }} className={INPUT_CLASS} />
              {roles && roleQuery && !role && <span className="block text-xs text-amber-700 dark:text-amber-400">
                {unchangedRole ? "This saved role is missing from Discord." : "Select a role from the list."}
              </span>}
            </label>
          )}
        </div>
        {method === "permanent" && <p className="text-xs opacity-70">Players keep this tag if they lose the role or you change the mapping.</p>}
        {tag?.discord_role_id && !tag.role_permanent && !unchangedRole && !invalidRole && (
          <p className="text-xs text-amber-700 dark:text-amber-400">Crabby will recheck current holders when you save. Players who no longer qualify lose role-based access. Manual and permanent unlocks stay with the player.</p>
        )}
        <div className="grid gap-4 sm:grid-cols-2">
          <label className="space-y-1">
            <span className="block text-xs font-medium opacity-70">Tag ID {tag ? "(permanent)" : "(lowercase, e.g. halloween-2026-pumpkin)"}</span>
            <input name="id" required readOnly={!!tag} maxLength={96} pattern="[a-z0-9][a-z0-9_\-]*" value={values.id} onChange={(event) => setValues({ ...values, id: event.target.value })} className={`${INPUT_CLASS} read-only:opacity-60`} />
          </label>
          <label className="space-y-1">
            <span className="block text-xs font-medium opacity-70">Display name</span>
            <input name="name" required maxLength={160} value={values.name} onChange={(event) => setValues({ ...values, name: event.target.value })} className={INPUT_CLASS} />
          </label>
          <label className="space-y-1">
            <span className="block text-xs font-medium opacity-70">Nexo glyph ID</span>
            <input name="glyph_id" list="tag-glyphs" autoComplete="off" required maxLength={128} pattern="[a-z0-9][a-z0-9_\-]*" placeholder="Search glyphs or enter an ID" value={values.glyph_id} onChange={(event) => setValues({ ...values, glyph_id: event.target.value })} className={INPUT_CLASS} />
            {values.glyph_id && <span className="flex flex-wrap gap-1.5 pt-1" aria-live="polite"><GlyphAvailability catalogues={catalogues} id={values.glyph_id} /></span>}
          </label>
          <label className="space-y-1">
            <span className="block text-xs font-medium opacity-70">Display order (lowest first)</span>
            <input name="sort_order" type="number" required step="1" min="-2147483648" max="2147483647" value={values.sort_order} onChange={(event) => setValues({ ...values, sort_order: event.target.value })} className={INPUT_CLASS} />
          </label>
        </div>
        <label className="block space-y-1">
          <span className="block text-xs font-medium opacity-70">Description shown in-game (optional)</span>
          <input name="description" maxLength={1024} value={values.description} onChange={(event) => setValues({ ...values, description: event.target.value })} className={INPUT_CLASS} />
        </label>
        <label className="flex items-start gap-2 text-sm">
          <input type="checkbox" name="enabled" checked={values.enabled} onChange={(event) => setValues({ ...values, enabled: event.target.checked })} className="mt-1 accent-orange-500" />
          <span>Enabled <span className="block text-xs opacity-60">Disabling hides this tag and pauses new Discord grants. Role-only tags still expire on role loss.</span></span>
        </label>
        <Button type="submit" size="sm" disabled={pending || invalidRole}>{pending ? "Saving…" : tag ? "Save tag" : "Create tag"}</Button>
      </fieldset>
      <p aria-live="polite" role={state.status === "error" ? "alert" : "status"} className={`text-sm ${state.status === "error" ? "text-red-500" : "text-green-600 dark:text-green-400"}`}>
        {state.message}
      </p>
    </form>
  );
}
