import SlashCommand from "../../structures/SlashCommand.js";
import { primaryContainer, successContainer, privateError, privateMessage } from "../../utils/embeds.js";
import { requireModerator } from "../../utils/discordAccess.js";
import {
  addStreamChannel,
  removeStreamChannel,
  getAllStreamChannels,
  type Platform,
} from "../../utils/appDb.js";
import {
  SlashCommandBuilder,
  type SlashCommandSubcommandBuilder,
  type ChatInputCommandInteraction,
  type RESTPostAPIApplicationCommandsJSONBody,
  PermissionFlagsBits,
} from "discord.js";

const PLATFORMS = [
  { name: "YouTube", value: "youtube" },
  { name: "Twitch", value: "twitch" },
  { name: "TikTok", value: "tiktok" },
] satisfies { name: string; value: Platform }[];

function streamTarget(sub: SlashCommandSubcommandBuilder) {
  return sub
    .addStringOption(opt => opt.setName("platform").setDescription("The streaming platform")
      .setRequired(true).addChoices(...PLATFORMS))
    .addStringOption(opt => opt.setName("channel_id").setRequired(true)
      .setDescription("Channel ID (YouTube) or username (Twitch/TikTok)"));
}

export default class StreamsCommand extends SlashCommand {
  constructor() {
    super("streams", "Manage streaming channel monitors", {
      guildOnly: true,
      cooldown: 5,
    });
  }

  async execute(interaction: ChatInputCommandInteraction) {
    if (!await requireModerator(interaction)) return;

    const { options } = interaction;
    const action = options.getSubcommand(true);
    if (action === "list") return this.handleList(interaction);
    if (action !== "add" && action !== "remove") {
      await interaction.reply(privateError("**Error!** Unknown subcommand"));
      return;
    }
    const name = options.getString("platform", true);
    const platform = PLATFORMS.find(p => p.value === name)?.value;
    if (!platform) {
      await interaction.reply(privateError(`**Error!** Invalid platform. Use: ${PLATFORMS.map(p => p.value).join(", ")}`));
      return;
    }
    const channelId = options.getString("channel_id", true).trim();
    if (action === "remove") {
      const removed = await removeStreamChannel(platform, channelId);
      await interaction.reply(removed
        ? privateMessage(successContainer(`### Stream Channel Removed\n**Platform:** ${platform}\n**Channel:** \`${channelId}\``))
        : privateError("**Error!** No stream channel found with that platform and ID."));
      return;
    }
    const user = options.getUser("user", true);
    const displayName = options.getString("name")?.trim() ?? undefined;
    try {
      await addStreamChannel(platform, channelId, user.id, displayName);
      await interaction.reply(privateMessage(
        successContainer(`### Stream Channel Added\n**Platform:** ${platform}\n**Channel:** \`${channelId}\`${displayName ? ` (${displayName})` : ""}\n**Discord User:** <@${user.id}>\n\nThey will receive the live role when this channel goes live.`),
      ));
    } catch {
      await interaction.reply(privateError("**Error!** Failed to add stream channel. It may already exist."));
    }
  }

  private async handleList(interaction: ChatInputCommandInteraction) {
    const channels = await getAllStreamChannels();

    if (channels.length === 0) {
      await interaction.reply(privateMessage(primaryContainer("### Monitored Streams\nNo stream channels are being monitored.")));
      return;
    }

    const lines = channels.map((ch) => {
      const name = ch.display_name ? ` (${ch.display_name})` : "";
      return `- **${ch.platform}** · \`${ch.channel_id}\`${name} → <@${ch.discord_user_id}>`;
    });

    await interaction.reply(privateMessage(primaryContainer(`### Monitored Streams\n${lines.join("\n")}`)));
  }

  async build(): Promise<RESTPostAPIApplicationCommandsJSONBody> {
    const builder = new SlashCommandBuilder()
      .setName(this.name)
      .setDescription(this.description)
      .addSubcommand(sub => streamTarget(sub.setName("add").setDescription("Add a streaming channel to monitor"))
        .addUserOption(opt => opt.setName("user").setDescription("Discord user to receive the live role").setRequired(true))
        .addStringOption(opt => opt.setName("name").setDescription("Optional display name for the channel").setRequired(false)))
      .addSubcommand(sub => streamTarget(sub.setName("remove").setDescription("Remove a streaming channel from monitoring")))
      .addSubcommand(sub => sub.setName("list").setDescription("List all monitored streaming channels"))
      .setDefaultMemberPermissions(PermissionFlagsBits.ManageMessages)
      .setDMPermission(false);
    return builder.toJSON();
  }
}
