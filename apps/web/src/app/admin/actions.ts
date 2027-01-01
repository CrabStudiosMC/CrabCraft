"use server";

import { auth } from "@/lib/auth";
import { listDiscordGalleryChannels, listDiscordSeasonRoles } from "@/lib/discord";
import {
  createSeason,
  getAdminSeasons,
  SeasonError,
  setCurrentSeason,
  updateSeason,
} from "@crabcraft/db/queries/seasons";
import { setPlayerRole } from "@crabcraft/db/queries/web";
import { revalidatePath } from "next/cache";

async function requireAdmin() {
  const session = await auth();
  if (session?.user?.role !== "admin") throw new SeasonError("Administrator access is required.");
}

function text(value: FormDataEntryValue | null) {
  if (typeof value !== "string") throw new SeasonError("Check the season details and try again.");
  return value.trim();
}

async function changeSeason(change: () => Promise<void>) {
  try {
    await requireAdmin();
    await change();
    for (const path of [
      "/admin", "/", "/wrapped", "/leaderboard", "/leaderboard/advancements",
      "/leaderboard/headhunters", "/leaderboard/headhunters/manage", "/awards",
    ]) revalidatePath(path);
    return { error: null };
  } catch (error) {
    if (error instanceof SeasonError) return { error: error.message };
    console.error("Failed to save season", error);
    return { error: "Could not confirm the change. Refresh to check the season." };
  }
}

async function checkDiscordIds(
  ids: string[], list: () => Promise<{ id: string }[]>, kind: "roles" | "channels", invalid: string,
) {
  if (!ids.length) return;
  const options = await list().catch(() => null);
  if (!options) throw new SeasonError(`Could not check Discord ${kind}. Try again.`);
  const allowed = new Set(options.map(option => option.id));
  if (ids.some(id => !allowed.has(id))) throw new SeasonError(invalid);
}

export async function saveSeasonAction(form: FormData) {
  return changeSeason(async () => {
    const id = text(form.get("id"));
    const operation = form.get("operation");
    if (operation !== "create" && operation !== "update") throw new SeasonError("Invalid season action.");
    const previous = operation === "update"
      ? (await getAdminSeasons()).find((season) => season.id === id)
      : { discord_role_id: null, gallery_channel_ids: [] };
    if (!previous) throw new SeasonError("Season not found.");

    // Disabled controls are omitted when Discord is unavailable.
    const role = form.has("discord_role_id")
      ? text(form.get("discord_role_id")) || null
      : previous.discord_role_id;
    const channels = form.has("gallery_channel_ids")
      ? form.getAll("gallery_channel_ids").map(text).filter(Boolean)
      : previous.gallery_channel_ids;

    const addedRoles = role && role !== previous.discord_role_id ? [role] : [];
    const savedChannels = new Set(previous.gallery_channel_ids);
    const addedChannels = channels.filter(id => !savedChannels.has(id));
    await checkDiscordIds(addedRoles, listDiscordSeasonRoles, "roles", "Select an available season role.");
    await checkDiscordIds(addedChannels, listDiscordGalleryChannels, "channels", "Select a forum or media channel from this server.");

    const data = {
      name: text(form.get("name")),
      start_date: text(form.get("start_date")) || null,
      end_date: text(form.get("end_date")) || null,
      discord_role_id: role,
      gallery_channel_ids: channels,
    };
    if (operation === "create") await createSeason({ id, ...data });
    else await updateSeason(id, data);
  });
}

export async function setCurrentSeasonAction(id: string) {
  return changeSeason(() => setCurrentSeason(text(id)));
}

export async function setRoleAction(formData: FormData) {
  await requireAdmin();
  const discordId = formData.get("discordId");
  const role = formData.get("role");
  if (typeof discordId !== "string" || !/^\d{17,20}$/.test(discordId)) throw new Error("Invalid Discord ID");
  if (role !== "unverified" && role !== "verified") throw new Error("Invalid verification status");
  await setPlayerRole(discordId, role);
  revalidatePath("/admin");
}
