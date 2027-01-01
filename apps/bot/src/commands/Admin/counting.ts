import SlashCommand from "../../structures/SlashCommand.js";
import { primaryContainer, successContainer, privateError, privateMessage } from "../../utils/embeds.js";
import config from "../../utils/config.js";
import { requireModerator } from "../../utils/discordAccess.js";
import {
  getCountingState,
  setCountingState,
} from "../../utils/appDb.js";
import {
  SlashCommandBuilder,
  type ChatInputCommandInteraction,
  type RESTPostAPIApplicationCommandsJSONBody,
  PermissionFlagsBits,
} from "discord.js";

export default class CountingCommand extends SlashCommand {
  constructor() {
    super("counting", "Manage the counting channel state", {
      guildOnly: true,
      cooldown: 5,
    });
  }

  async execute(interaction: ChatInputCommandInteraction) {
    if (!await requireModerator(interaction)) return;

    if (!config.COUNTING_CHANNEL_ID) {
      await interaction.reply(privateError(
        "**Error!** No counting channel configured (set `channels.counting` in `apps/bot/config.json`).",
      ));
      return;
    }

    const sub = interaction.options.getSubcommand(true);
    switch (sub) {
      case "set":
        await this.handleSet(interaction);
        break;
      case "view":
        await this.handleView(interaction);
        break;
      default:
        await interaction.reply(privateError("**Error!** Unknown subcommand"));
        break;
    }
  }

  private async handleSet(interaction: ChatInputCommandInteraction) {
    const value = interaction.options.getInteger("number", true);
    if (value < 0) {
      await interaction.reply(privateError("**Error!** Count must be 0 or greater."));
      return;
    }

    await setCountingState(config.COUNTING_CHANNEL_ID, value, null);
    await interaction.reply(privateMessage(
      successContainer(`### Counting Updated\n**Current count:** \`${value}\`\nNext valid number is \`${value + 1}\`. Anyone may post it.`),
    ));
  }

  private async handleView(interaction: ChatInputCommandInteraction) {
    const state = await getCountingState(config.COUNTING_CHANNEL_ID);
    if (!state) {
      await interaction.reply(privateMessage(
        primaryContainer("### Counting\nNo state recorded yet. Use `/counting set` to seed it."),
      ));
      return;
    }

    const lastLine = state.last_user_id ? `**Last counter:** <@${state.last_user_id}>\n` : "";
    await interaction.reply(privateMessage(
      primaryContainer(`### Counting\n**Current count:** \`${state.current_count}\`\n**Next valid:** \`${state.current_count + 1}\`\n${lastLine}-# Channel: <#${config.COUNTING_CHANNEL_ID}>`),
    ));
  }

  async build(): Promise<RESTPostAPIApplicationCommandsJSONBody> {
    const builder = new SlashCommandBuilder()
      .setName(this.name)
      .setDescription(this.description)
      .addSubcommand((sub) =>
        sub
          .setName("set")
          .setDescription("Seed or override the current count")
          .addIntegerOption((opt) =>
            opt
              .setName("number")
              .setDescription("Current count (the last valid number posted)")
              .setMinValue(0)
              .setRequired(true),
          ),
      )
      .addSubcommand((sub) =>
        sub.setName("view").setDescription("View the current counting state"),
      )
      .setDefaultMemberPermissions(PermissionFlagsBits.ManageMessages)
      .setDMPermission(false);

    return builder.toJSON();
  }
}
