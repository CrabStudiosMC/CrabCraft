import {
  ActionRowBuilder,
  ButtonBuilder,
  ButtonStyle,
  MessageFlags,
  PermissionFlagsBits,
  SlashCommandBuilder,
  type ChatInputCommandInteraction,
  type RESTPostAPIApplicationCommandsJSONBody,
} from "discord.js";
import SlashCommand from "../../structures/SlashCommand.js";
import { CLAIM_ROLE_PREFIX, isClaimableRole } from "../../utils/claimRole.js";

export default class ClaimRoleCommand extends SlashCommand {
  constructor() {
    super("claimrole", "Post a button for members to claim a role", {
      guildOnly: true,
    });
  }

  async execute(interaction: ChatInputCommandInteraction) {
    if (!interaction.inCachedGuild()) return;

    const { member, guild } = interaction;
    const role = interaction.options.getRole("role", true);
    if (
      !member.permissions.has(PermissionFlagsBits.ManageRoles) ||
      (member.id !== guild.ownerId && member.roles.highest.comparePositionTo(role) <= 0)
    ) {
      await interaction.reply({
        content: "You need permission to manage that role.",
        flags: MessageFlags.Ephemeral,
      });
      return;
    }

    if (!isClaimableRole(role)) {
      await interaction.reply({
        content: "Choose a non-staff role that I can assign. My highest role must be above it.",
        flags: MessageFlags.Ephemeral,
      });
      return;
    }

    // Discord limits button labels to 80 characters, including "Claim " and " role".
    const name = role.name.length > 69 ? `${role.name.slice(0, 68)}…` : role.name;
    const button = new ButtonBuilder()
      .setCustomId(`${CLAIM_ROLE_PREFIX}${role.id}`)
      .setLabel(`Claim ${name} role`)
      .setStyle(ButtonStyle.Primary);
    await interaction.reply({
      components: [new ActionRowBuilder<ButtonBuilder>().addComponents(button)],
    });
  }

  async build(): Promise<RESTPostAPIApplicationCommandsJSONBody> {
    return new SlashCommandBuilder()
      .setName(this.name)
      .setDescription(this.description)
      .addRoleOption((option) =>
        option.setName("role").setDescription("Role to claim").setRequired(true),
      )
      .setDefaultMemberPermissions(PermissionFlagsBits.ManageRoles)
      .setDMPermission(false)
      .toJSON();
  }
}
