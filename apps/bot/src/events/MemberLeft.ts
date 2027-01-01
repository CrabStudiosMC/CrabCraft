import type { GuildMember, PartialGuildMember, TextChannel } from "discord.js";
import config from "../utils/config.js";
import logger from "../utils/logger.js";
import { logMemberLeft } from "../utils/embeds.js";
import mysql, { findDiscordAccount } from "../utils/database.js";
import * as appDb from "../utils/appDb.js";
import { fetchPlayerName } from "../utils/mojang.js";
import * as applications from "../utils/applicationChannel.js";

type Member = GuildMember | PartialGuildMember;

// Each cleanup is independent. A failed Discord or database request must not skip later steps.
async function attempt<T>(operation: string, run: () => Promise<T>) {
  try {
    return await run();
  } catch (error) {
    logger.error(`Failed to ${operation}:`, error);
  }
}

async function updateMembership(member: Member, present: boolean) {
  if (member.user.bot || member.guild.id !== config.GUILD_ID) return false;
  await attempt("update Discord membership", () => appDb.setPlayerDiscordMembership(member.id, present));
  return true;
}

export async function onMemberJoined(member: GuildMember) {
  if (await updateMembership(member, true)) await applications.createApplicationChannelFor(member);
}

export default class MemberLeftEvent {
  async execute(member: Member) {
    if (!await updateMembership(member, false)) return;
    const { id, guild } = member;
    const row = await attempt("find application channel", () => appDb.getApplicationChannelByApplicant(id));
    const account = await attempt("check MariaDB for departing member", () => findDiscordAccount(id));
    if (account) {
      await attempt("remove whitelist entry", () =>
        mysql.query("DELETE FROM discordsrv_accounts WHERE discord = ?", [id]));
      await attempt("log departing member", async () => {
        const name = await fetchPlayerName(account.uuid);
        const channel = await guild.channels.fetch(config.LOG_CHANNEL_ID) as TextChannel | null;
        await channel?.send({ content: logMemberLeft(`<@${id}>`, name) });
      });
    }

    // Log before saving the transcript. Resolved applications already have one.
    if (row) await applications.finalizeApplicationChannel(guild, row, !row.delete_after);
    await attempt("cancel pending applications", () => appDb.cancelPendingApplications(id));
    await attempt("remove alt accounts", () => appDb.deleteAllAltsForUser(id));
  }
}
