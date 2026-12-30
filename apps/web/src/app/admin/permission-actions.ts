"use server";

import { revalidatePath } from "next/cache";
import { AccessError, setDiscordAccess } from "@crabcraft/db/queries/access";
import { auth } from "@/lib/auth";
import { BOOTSTRAP_ADMIN_ROLE_ID, DISCORD_GUILD_ID, listDiscordRoles } from "@/lib/discord";

export type PermissionActionState = {
  status: "idle" | "success" | "error";
  message: string;
};

export async function savePermissionsAction(
  _previous: PermissionActionState,
  formData: FormData,
): Promise<PermissionActionState> {
  const session = await auth();
  if (session?.user?.role !== "admin") return { status: "error", message: "Administrator access is required." };

  try {
    const roles = new Set((await listDiscordRoles()).map((role) => role.id));
    function selectedRole(field: string) {
      const values = formData.getAll(field);
      const value = values[0];
      if (values.length !== 1 || typeof value !== "string" || (value !== "" && !roles.has(value))) {
        throw new AccessError("Choose a current Discord role or select None.");
      }
      return value || null;
    }

    const access = {
      admin_role_id: selectedRole("admin_role_id"),
      moderator_role_id: selectedRole("moderator_role_id"),
      game_master_role_id: selectedRole("game_master_role_id"),
    };
    if (!access.admin_role_id && !roles.has(BOOTSTRAP_ADMIN_ROLE_ID)) {
      return { status: "error", message: "Keep an administrator role until the fixed admin role is available." };
    }
    await setDiscordAccess(DISCORD_GUILD_ID, access);
    revalidatePath("/admin");
    revalidatePath("/leaderboard/headhunters");
    return { status: "success", message: "Permissions saved." };
  } catch (error) {
    if (error instanceof AccessError) return { status: "error", message: error.message };
    console.error("Failed to save Discord permissions", error);
    return { status: "error", message: "Couldn’t save permissions. Refresh to check the current roles." };
  }
}
