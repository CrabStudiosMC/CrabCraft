"use client";

import { useActionState, useState, type InputHTMLAttributes, type ReactNode } from "react";
import type { AdminTag } from "@crabcraft/db/queries/tag-admin";
import { saveTagAction, type TagActionState } from "@/app/admin/tag-actions";
import { Button } from "@/components/ui/button";

const INITIAL_STATE: TagActionState = { status: "idle", message: "" };
const INPUT_CLASS = "w-full rounded-lg border border-[var(--line)] bg-[var(--paper)] px-3 py-2 text-sm";

const EMPTY = { id: "", name: "", description: "", glyph_id: "", sort_order: "0", enabled: true };
const METHODS = [
  ["active", "While holding a Discord role"],
  ["permanent", "Permanent from a Discord role"],
  ["manual", "Manual grants and events only"],
] as const;
const ID_PATTERN = String.raw`[a-z0-9][a-z0-9_\-]*`;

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
  const savedRole = tag?.discord_role_id ?? "";
  const initialMethod = tag && !savedRole ? "manual" : tag?.role_permanent ? "permanent" : "active";
  const [method, setMethod] = useState<typeof METHODS[number][0]>(initialMethod);
  const [roleQuery, setRoleQuery] = useState(savedRole);
  const role = roles?.find(option => option.id === roleQuery);
  const manual = method === "manual";
  const changed = !tag || method !== initialMethod || (!manual && roleQuery !== savedRole);
  const invalidRole = changed && !manual && !role;
  const [values, setValues] = useState(() => tag ? { ...tag, sort_order: String(tag.sort_order) } : EMPTY);
  const [state, action, pending] = useActionState(async (previous: TagActionState, formData: FormData) => {
    const result = await saveTagAction(previous, formData);
    if (result.status === "success" && !tag) {
      setValues(EMPTY);
      setRoleQuery("");
      setMethod("active");
    }
    return result;
  }, INITIAL_STATE);

  function field(name: Exclude<keyof typeof EMPTY, "enabled">, label: string, input: InputHTMLAttributes<HTMLInputElement>, after?: ReactNode) {
    return (
      <label className="block space-y-1">
        <span className="block text-xs font-medium opacity-70">{label}</span>
        <input required className={INPUT_CLASS} {...input} name={name} value={values[name]}
          onChange={event => setValues({ ...values, [name]: event.target.value })} />
        {after}
      </label>
    );
  }

  return (
    <form action={action} className="space-y-4">
      <input type="hidden" name="operation" value={tag ? "update" : "create"} />
      {changed && <>
        <input type="hidden" name="unlock_method" value={method} />
        {!manual && <input type="hidden" name="discord_role_id" value={role?.id ?? ""} />}
      </>}
      <fieldset disabled={pending} className="space-y-4 disabled:opacity-60">
        <div className="grid gap-4 sm:grid-cols-2">
          <label className="space-y-1">
            <span className="block text-xs font-medium opacity-70">Unlock method</span>
            <select value={method} onChange={event => setMethod(METHODS[event.target.selectedIndex][0])} className={INPUT_CLASS}>
              {METHODS.map(([key, label]) => <option key={key} value={key}>{label}</option>)}
            </select>
          </label>
          {!manual && (
            <label className="min-w-0 space-y-1">
              <span className="block text-xs font-medium opacity-70">Discord role</span>
              <input list="tag-roles" required autoComplete="off" placeholder="Search roles by name or ID" disabled={!roles}
                value={role?.label ?? roleQuery} onChange={(event) => {
                  const value = event.target.value;
                  setRoleQuery(roles?.find((option) => option.label === value)?.id ?? value);
                }} className={INPUT_CLASS} />
              {roles && roleQuery && !role && <span className="block text-xs text-amber-700 dark:text-amber-400">
                {changed ? "Select a role from the list." : "This saved role is missing from Discord."}
              </span>}
            </label>
          )}
        </div>
        {method === "permanent" && <p className="text-xs opacity-70">Players keep this tag if they lose the role or you change the mapping.</p>}
        {savedRole && initialMethod === "active" && changed && !invalidRole && (
          <p className="text-xs text-amber-700 dark:text-amber-400">Crabby will recheck current holders when you save. Players who no longer qualify lose role-based access. Manual and permanent unlocks stay with the player.</p>
        )}
        <div className="grid gap-4 sm:grid-cols-2">
          {field("id", tag ? "Tag ID (permanent)" : "Tag ID (lowercase, e.g. summer-festival)", {
            readOnly: !!tag, maxLength: 96, pattern: ID_PATTERN, className: `${INPUT_CLASS} read-only:opacity-60`,
          })}
          {field("name", "Display name", { maxLength: 160 })}
          {field("glyph_id", "Nexo glyph ID", {
            list: "tag-glyphs", autoComplete: "off", maxLength: 128, pattern: ID_PATTERN, placeholder: "Search glyphs or enter an ID",
          }, values.glyph_id && <span className="flex flex-wrap gap-1.5 pt-1" aria-live="polite"><GlyphAvailability catalogues={catalogues} id={values.glyph_id} /></span>)}
          {field("sort_order", "Display order (lowest first)", { type: "number", step: "1", min: "-2147483648", max: "2147483647" })}
        </div>
        {field("description", "Description shown in-game (optional)", { required: false, maxLength: 1024 })}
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
