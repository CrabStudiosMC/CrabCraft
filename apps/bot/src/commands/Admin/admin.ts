import SlashCommand from "../../structures/SlashCommand.js";
import { primaryContainer, logAccept, logAdminWipe, privateError, privateMessage } from "../../utils/embeds.js";
import config from "../../utils/config.js";
import { getSeasonAccess, requireModerator } from "../../utils/discordAccess.js";
import mysql, { findDiscordAccount } from "../../utils/database.js";
import * as appDb from "../../utils/appDb.js";
import { resolveUsername, fetchPlayerName } from "../../utils/mojang.js";
import { deleteAllAltsForUser } from "../../utils/appDb.js";
import {
  buildApplicationHubButton,
  buildApplicationHubContainer,
} from "../../utils/applicationChannel.js";
import { buildTriggerButtons, buildTriggerEmbed } from "../../utils/ticket.js";
import { buildSeasonAccessMessage, SEASON_SETUP_ERROR } from "../../utils/seasonAccess.js";
import { buildRulesInfoComponents } from "../../utils/rulesInfo.js";
import { postLeaderboard } from "../../utils/leaderboard.js";
import {
  SlashCommandBuilder,
  type ChatInputCommandInteraction,
  type RESTPostAPIApplicationCommandsJSONBody,
  ChannelType,
  PermissionFlagsBits,
  MessageFlags,
  type Guild,
  type NewsChannel,
  type TextChannel,
} from "discord.js";

async function removeSeasonRole(guild: Guild, userId: string): Promise<string> {
  const season = await getSeasonAccess(guild);
  if (!season) return `\nCould not remove the season role. ${SEASON_SETUP_ERROR}`;
  try {
    const member = await guild.members.fetch(userId);
    await member.roles.remove(season.roleId);
    return "";
  } catch {
    return `\nCould not confirm removal of the ${season.name} role. Check the member in Discord.`;
  }
}

export default class AdminCommand extends SlashCommand {
  constructor() {
    super("admin", "Administrative utilities", {
      guildOnly: true,
      cooldown: 5,
    });
  }

  async execute(interaction: ChatInputCommandInteraction) {
    if (!await requireModerator(interaction)) return;

    const sub = interaction.options.getSubcommand(true);
    switch (sub) {
      case "whitelist":
        await this.handleWhitelist(interaction);
        break;

      case "wipe-discord":
        await this.handleWipeDiscord(interaction);
        break;

      case "wipe-minecraft":
        await this.handleWipeMinecraft(interaction);
        break;

      case "send":
        await this.handleSend(interaction);
        break;

      default:
        await interaction.reply(privateError("**Error!** Unknown subcommand"));
        break;
    }
  }

  private async handleWhitelist(
    interaction: ChatInputCommandInteraction,
  ) {
    const targetUser = interaction.options.getUser("user", true);
    const minecraftUsername = interaction.options
      .getString("username", true)
      .trim();

    const resolved = await resolveUsername(minecraftUsername);
    if (!resolved) {
      await interaction.reply(privateError(
        `**Sorry**, the provided username: \`${minecraftUsername}\` is not a valid Minecraft Java username.`,
      ));
      return;
    }

    const applicant = await interaction
      .guild!.members.fetch(targetUser.id)
      .catch(() => null);
    if (!applicant) {
      await interaction.reply(privateError("**Error!** The specified Discord user is not in this server."));
      return;
    }

    const UUID = resolved.uuid;

    try {
      const existing = await mysql.query(
        "SELECT * FROM discordsrv_accounts WHERE uuid = ? OR discord = ?",
        [UUID, targetUser.id],
      );
      if (existing.length > 0) {
        await interaction.reply(privateError("**Error!** This Discord user or Minecraft account is already linked/whitelisted."));
        return;
      }
    } catch {
      // Fallthrough
    }

    const season = await getSeasonAccess(interaction.guild!);
    if (!season) {
      await interaction.reply(privateError(SEASON_SETUP_ERROR));
      return;
    }

    try {
      await mysql.query(
        "INSERT INTO discordsrv_accounts (uuid, discord) VALUES (?, ?)",
        [UUID, targetUser.id],
      );
    } catch {
      await interaction.reply(privateError("**Error!** Unable to add this user to the whitelist. They may already be whitelisted."));
      return;
    }

    const roleGranted = await applicant.roles.add(season.roleId).catch(() => null);

    await appDb.upsertUser({
      discordId: applicant.id,
      discordUsername: applicant.user.username,
      minecraftUsername: minecraftUsername,
      minecraftUuid: UUID,
    });

    const logChannel = await interaction.guild!.channels
      .fetch(config.LOG_CHANNEL_ID)
      .catch(() => null) as TextChannel | null;
    if (logChannel) {
      await logChannel.send({
        content: logAccept(applicant.id, minecraftUsername, `${interaction.user}`),
        allowedMentions: { parse: [] },
      });
    }

    await interaction.reply(privateMessage(
      primaryContainer(`## User Whitelisted\nSuccessfully whitelisted <@${applicant.id}> as \`${minecraftUsername}\`.${roleGranted ? "" : `\nCould not grant the ${season.name} role. Check the bot's role permissions.`}`),
    ));
  }

  private async handleWipeDiscord(
    interaction: ChatInputCommandInteraction,
  ) {
    const targetUser = interaction.options.getUser("user", true);

    const account = await findDiscordAccount(targetUser.id).catch(() => undefined);
    if (!account) {
      await interaction.reply(privateError("No data found for that Discord user."));
      return;
    }

    const playerName = await fetchPlayerName(account.uuid);

    try {
      await mysql.query(
        "DELETE FROM discordsrv_accounts WHERE discord = ?",
        [targetUser.id],
      );
    } catch {
      await interaction.reply(privateError("**Error!** Failed to wipe data for that Discord user."));
      return;
    }

    // Also remove any alt accounts
    try {
      await deleteAllAltsForUser(targetUser.id);
    } catch {
      // Non-critical — continue with wipe
    }

    // Unlink the Minecraft account in the app database too, otherwise the
    // account stays claimed as their primary and can't be re-linked or added
    // as someone's alt.
    try {
      await appDb.clearPlayerMinecraftLinkByDiscordId(targetUser.id);
    } catch {
      // Non-critical — continue with wipe
    }

    const roleWarning = await removeSeasonRole(interaction.guild!, targetUser.id);

    const logChannel = await interaction.guild!.channels
      .fetch(config.LOG_CHANNEL_ID)
      .catch(() => null) as TextChannel | null;
    if (logChannel) {
      await logChannel.send({
        content: logAdminWipe(`<@${targetUser.id}>`, playerName, `${interaction.user}`),
      });
    }

    await interaction.reply(privateMessage(
      primaryContainer(`## Wipe Complete\nData wiped for <@${targetUser.id}>. Removed linked Minecraft account \`${playerName}\` from the database.${roleWarning}`),
    ));
  }

  private async handleWipeMinecraft(
    interaction: ChatInputCommandInteraction,
  ) {
    const minecraftUsername = interaction.options
      .getString("username", true)
      .trim();

    const resolved = await resolveUsername(minecraftUsername);
    if (!resolved) {
      await interaction.reply(privateError(
        `**Sorry**, the provided username: \`${minecraftUsername}\` is not a valid Minecraft Java username.`,
      ));
      return;
    }

    const UUID = resolved.uuid;

    let linkedDiscordId: string | undefined = undefined;
    try {
      const rows = await mysql.query<{ discord: string }[]>(
        "SELECT discord FROM discordsrv_accounts WHERE uuid = ? LIMIT 1",
        [UUID],
      );
      if (rows.length > 0) linkedDiscordId = rows[0].discord;
    } catch {
      // ignore
    }

    try {
      await mysql.query(
        "DELETE FROM discordsrv_accounts WHERE uuid = ?",
        [UUID],
      );
    } catch {
      await interaction.reply(privateError("**Error!** Failed to wipe data for that Minecraft account."));
      return;
    }

    // Also remove any alt accounts for the linked Discord user
    if (linkedDiscordId) {
      try {
        await deleteAllAltsForUser(linkedDiscordId);
      } catch {
        // Non-critical — continue with wipe
      }
    }

    // Unlink the account in the app database too, otherwise it stays claimed
    // as someone's primary and can't be re-linked or added as an alt.
    try {
      await appDb.clearPlayerMinecraftLinkByUuid(UUID);
    } catch {
      // Non-critical — continue with wipe
    }

    const roleWarning = linkedDiscordId
      ? await removeSeasonRole(interaction.guild!, linkedDiscordId)
      : "";

    const logChannel = await interaction.guild!.channels
      .fetch(config.LOG_CHANNEL_ID)
      .catch(() => null) as TextChannel | null;
    if (logChannel) {
      await logChannel.send({
        content: logAdminWipe(
          linkedDiscordId ? `<@${linkedDiscordId}>` : `\`${minecraftUsername}\``,
          minecraftUsername,
          `${interaction.user}`,
          linkedDiscordId ? `Linked Discord <@${linkedDiscordId}> removed.` : undefined,
        ),
      });
    }

    await interaction.reply(privateMessage(
      primaryContainer(`## Wipe Complete\nData wiped for Minecraft user \`${minecraftUsername}\`${linkedDiscordId ? ` (Linked Discord: <@${linkedDiscordId}>)` : ""}.${roleWarning}`),
    ));
  }

  /** Post one of the server panels/embeds in the current channel. */
  private async handleSend(interaction: ChatInputCommandInteraction) {
    const which = interaction.options.getString("message", true);

    const channel = interaction.channel;
    if (
      !channel ||
      (channel.type !== ChannelType.GuildText &&
        channel.type !== ChannelType.GuildAnnouncement)
    ) {
      await interaction.reply(privateError("**Error!** This must be run in a text or announcement channel."));
      return;
    }
    const textChannel = channel as TextChannel | NewsChannel;

    // The leaderboard is stateful (its message is tracked + auto-updated),
    // so it has its own flow.
    if (which === "leaderboard") {
      await postLeaderboard(interaction, textChannel);
      return;
    }

    let label: string;
    try {
      switch (which) {
        case "application_hub":
          await textChannel.send({
            components: [
              buildApplicationHubContainer(),
              buildApplicationHubButton(),
            ],
            flags: MessageFlags.IsComponentsV2,
          });
          label = "Application hub";
          break;

        case "season_access": {
          const season = await getSeasonAccess(interaction.guild!);
          if (!season) {
            await interaction.reply(privateError(SEASON_SETUP_ERROR));
            return;
          }
          await textChannel.send({
            ...buildSeasonAccessMessage(season),
            // Ping @everyone, but render the season role without pinging it.
            allowedMentions: { parse: ["everyone"] },
          });
          label = "Season access panel";
          break;
        }

        case "rules_info":
          await textChannel.send({
            components: buildRulesInfoComponents(),
            flags: MessageFlags.IsComponentsV2,
          });
          label = "Rules & info";
          break;

        case "ticket_panel":
          await textChannel.send({
            components: [buildTriggerEmbed(), buildTriggerButtons()],
            flags: MessageFlags.IsComponentsV2,
          });
          label = "Ticket panel";
          break;

        default:
          await interaction.reply(privateError("**Error!** Unknown panel."));
          return;
      }
    } catch (e) {
      await interaction.reply(privateError(`**Error!** Failed to post the panel: ${(e as Error).message}`));
      return;
    }

    await interaction.reply(privateMessage(primaryContainer(`${label} posted.`)));
  }

  async build(): Promise<RESTPostAPIApplicationCommandsJSONBody> {
    const builder = new SlashCommandBuilder()
      .setName(this.name)
      .setDescription(this.description)
      .addSubcommand((sub) =>
        sub
          .setName("whitelist")
          .setDescription("Whitelist a Discord user with a Minecraft username")
          .addUserOption((opt) =>
            opt
              .setName("user")
              .setDescription("The Discord user to whitelist")
              .setRequired(true),
          )
          .addStringOption((opt) =>
            opt
              .setName("username")
              .setDescription("The user's Minecraft Java username")
              .setRequired(true),
          ),
      )
      .addSubcommand((sub) =>
        sub
          .setName("wipe-discord")
          .setDescription("Wipe data for a Discord user")
          .addUserOption((opt) =>
            opt
              .setName("user")
              .setDescription("The Discord user to wipe")
              .setRequired(true),
          ),
      )
      .addSubcommand((sub) =>
        sub
          .setName("wipe-minecraft")
          .setDescription("Wipe data for a Minecraft username")
          .addStringOption((opt) =>
            opt
              .setName("username")
              .setDescription("The Minecraft Java username to wipe")
              .setRequired(true),
          ),
      )
      .addSubcommand((sub) =>
        sub
          .setName("send")
          .setDescription("Post a panel/embed in this channel")
          .addStringOption((opt) =>
            opt
              .setName("message")
              .setDescription("Which panel to send")
              .setRequired(true)
              .addChoices(
                { name: "Application Hub", value: "application_hub" },
                { name: "Season Access", value: "season_access" },
                { name: "Rules & Info", value: "rules_info" },
                { name: "Ticket Panel", value: "ticket_panel" },
                { name: "Leaderboard", value: "leaderboard" },
              ),
          )
          .addIntegerOption((opt) =>
            opt
              .setName("season")
              .setDescription(
                "Pin the leaderboard to a season ID. Leave blank to follow the current season.",
              )
              .setMinValue(1),
          ),
      )
      .setDefaultMemberPermissions(PermissionFlagsBits.ManageMessages)
      .setDMPermission(false);

    return builder.toJSON();
  }
}
