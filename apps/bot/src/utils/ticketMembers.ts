import {
  SlashCommandBuilder,
  type RESTPostAPIApplicationCommandsJSONBody, type ChatInputCommandInteraction,
  type TextChannel,
} from "discord.js";

import logger from "./logger.js";
import config from "./config.js";
import { isCouncilMember, isModerator } from "./discordAccess.js";
import * as appDb from "./appDb.js";
import { resolveUsername } from "./mojang.js";
import { componentError, componentMessage, primaryContainer, privateError } from "./embeds.js";

import SlashCommand from "../structures/SlashCommand.js";

export type Target = { id: string; label: string };

/**
 * Resolve a target Discord user from the `user` or `username` command options
 * (a Minecraft username is mapped to its linked Discord account).
 */
export async function resolveTarget(
  interaction: ChatInputCommandInteraction,
): Promise<Target | { error: string }> {
  const userOpt = interaction.options.getUser("user", false);
  if (userOpt) return { id: userOpt.id, label: `<@${userOpt.id}>` };

  const username = interaction.options.getString("username", false)?.trim();
  if (!username) {
    return { error: "Provide either a Discord user or a Minecraft username." };
  }

  // Prefer the linked account in our database (no Mojang call, case-insensitive).
  let discordId = await appDb.getDiscordIdByMinecraftUsername(username);
  let displayName = username;

  // Fall back to resolving via Mojang, then matching by UUID (handles renames).
  if (!discordId) {
    const resolved = await resolveUsername(username);
    if (!resolved) {
      return {
        error: `\`${username}\` is not a valid Minecraft Java username.`,
      };
    }
    displayName = resolved.name;
    discordId = await appDb.getDiscordIdByMinecraftUuid(resolved.uuid);
  }

  if (!discordId) {
    return {
      error: `\`${displayName}\` isn't linked to a Discord account, so I can't add them by username. Provide their Discord user instead.`,
    };
  }

  return { id: discordId, label: `<@${discordId}> (\`${displayName}\`)` };
}

export class TicketMemberCommand extends SlashCommand {
  constructor(private readonly action: "add" | "remove") {
    super(action, action === "add" ? "Add a member to this ticket" : "Remove a member from this ticket",
      { guildOnly: true, cooldown: 3 });
  }

  async build(): Promise<RESTPostAPIApplicationCommandsJSONBody> {
    return new SlashCommandBuilder()
      .setName(this.name)
      .setDescription(this.description)
      .addUserOption(opt => opt.setName("user").setDescription(`The Discord user to ${this.action}`).setRequired(false))
      .addStringOption(opt => opt.setName("username")
        .setDescription("Their Minecraft username (if you don't know their Discord)").setRequired(false))
      .setDMPermission(false)
      .toJSON();
  }

  async execute(interaction: ChatInputCommandInteraction) {
    if (!interaction.guild || interaction.guildId !== config.GUILD_ID || !interaction.channelId) {
      await interaction.reply(privateError("**Error!** This command can only be used in a server."));
      return;
    }

    // Changes to membership should be visible to everyone in the private channel.
    await interaction.deferReply();
    const fail = async (reason: string) => {
      await interaction.editReply(componentError(`**Error!** ${reason}`));
    };
    const ticket = await appDb.getTicketByChannelId(interaction.channelId);
    if (!ticket) return fail("This command can only be used inside a ticket channel.");
    if (interaction.user.id !== ticket.opener_discord_id && !isCouncilMember(interaction) && !await isModerator(interaction)) {
      return fail("Only the ticket opener or staff can manage ticket members.");
    }

    const target = await resolveTarget(interaction);
    if ("error" in target) return fail(target.error);
    const { id, label } = target;
    const { permissionOverwrites } = interaction.channel as TextChannel;
    let notice: string;
    try {
      if (this.action === "add") {
        const member = await interaction.guild.members.fetch(id).catch(() => null);
        if (!member) return fail(`${label} is not in this server.`);
        await permissionOverwrites.edit(id, { ViewChannel: true, SendMessages: true, ReadMessageHistory: true });
        notice = `Added ${label} to this ticket.`;
      } else {
        if (id === interaction.user.id) return fail("You can't remove yourself from the ticket.");
        if (id === ticket.opener_discord_id) return fail("You can't remove the ticket opener.");
        if (!permissionOverwrites.cache.has(id)) return fail(`${label} hasn't been added to this ticket.`);
        await permissionOverwrites.delete(id, "Removed from ticket");
        notice = `Removed ${label} from this ticket.`;
      }
    } catch (error) {
      logger.error(`Ticket: failed to ${this.action} member:`, error);
      return fail(`Failed to ${this.action} them. Please try again.`);
    }
    await interaction.editReply(componentMessage(primaryContainer(notice)));
  }
}
