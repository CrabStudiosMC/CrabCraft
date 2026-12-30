"use client";

import { startTransition, useActionState, useState } from "react";
import type { DiscordAccess } from "@crabcraft/db/queries/access";
import { savePermissionsAction, type PermissionActionState } from "@/app/admin/permission-actions";
import { Button } from "@/components/ui/button";

const fields = [
  ["admin_role_id", "Administrator", "Manage seasons, tags, verification and permissions"],
  ["moderator_role_id", "Moderator", "View applications and players, edit Head Hunters and moderate in Discord"],
  ["game_master_role_id", "Game Master", "Edit Head Hunters scores"],
] as const;
const initialState: PermissionActionState = { status: "idle", message: "" };

export default function PermissionsTab({
  access,
  roles,
  bootstrapRoleId,
}: {
  access: DiscordAccess;
  roles: { id: string; name: string }[];
  bootstrapRoleId: string;
}) {
  const [selection, setSelection] = useState(access);
  const [result, save, pending] = useActionState(savePermissionsAction, initialState);
  const fixedAdmin = roles.find((role) => role.id === bootstrapRoleId);
  const changed = fields.some(([field]) => selection[field] !== access[field]);

  return (
    <div className="space-y-4">
      <h2 className="text-xl font-bold">Discord permissions</h2>
      <form
        className="rounded-xl bg-[var(--paper-2)]"
        onSubmit={(event) => {
          event.preventDefault();
          const form = new FormData(event.currentTarget);
          startTransition(() => save(form));
        }}
      >
        <fieldset disabled={pending} className="min-w-0 divide-y divide-[var(--line)]">
          {fields.map(([field, label, description]) => {
            const selected = selection[field];
            return (
              <label key={field} className="grid items-center gap-3 p-4 sm:grid-cols-[1fr_minmax(14rem,40%)] sm:p-5">
                <span>
                  <span className="block font-semibold">{label}</span>
                  <span className="text-sm opacity-60">{description}</span>
                </span>
                <select
                  name={field}
                  value={selected ?? ""}
                  onChange={(event) => setSelection({ ...selection, [field]: event.target.value || null })}
                  className="w-full min-w-0 rounded-lg border border-[var(--line)] bg-[var(--paper)] px-3 py-2 text-sm"
                >
                  <option value="">None</option>
                  {selected && !roles.some((role) => role.id === selected) && (
                    <option value={selected} disabled>Unavailable role ({selected})</option>
                  )}
                  {roles.map(({ id, name }) => (
                    <option key={id} value={id}>{name} · {id}</option>
                  ))}
                </select>
              </label>
            );
          })}
        </fieldset>
        <div className="flex flex-wrap items-center gap-3 border-t border-[var(--line)] p-4 sm:p-5">
          <p className="mr-auto text-sm opacity-70">
            {fixedAdmin ? <><strong>{fixedAdmin.name}</strong> always has administrator access.</>
              : "Fixed admin role unavailable. Check DISCORD_ADMIN_ROLE_ID."}
          </p>
          {!pending && (result.status === "error" || !changed) && (
            <span role="status" className={`text-sm ${result.status === "error" ? "text-red-700 dark:text-red-400" : "text-green-700 dark:text-green-400"}`}>
              {result.message}
            </span>
          )}
          <Button size="sm" disabled={!changed || pending} type="submit">
            {pending ? "Saving…" : "Save permissions"}
          </Button>
        </div>
      </form>
    </div>
  );
}
