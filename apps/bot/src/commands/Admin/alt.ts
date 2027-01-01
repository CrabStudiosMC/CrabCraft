import SlashCommand from "../../structures/SlashCommand.js";
import {
  componentError, componentMessage, primaryContainer, privateError, logAltAdded, logAltRemoved,
} from "../../utils/embeds.js";
import config from "../../utils/config.js";
import { isModerator } from "../../utils/discordAccess.js";
import * as appDb from "../../utils/appDb.js";
import { resolveUsername } from "../../utils/mojang.js";
import {
  ActionRowBuilder, ButtonBuilder, ButtonStyle, ComponentType, MessageFlags, PermissionFlagsBits,
  SlashCommandBuilder, type RESTPostAPIApplicationCommandsJSONBody, type ChatInputCommandInteraction, type TextChannel,
} from "discord.js";

const notice = (text: string) => componentMessage(primaryContainer(text));

async function confirmExtraAlt(interaction: ChatInputCommandInteraction, count: number) {
  const confirmId = `alt_add_confirm:${interaction.id}`;
  const cancelId = `alt_add_cancel:${interaction.id}`;
  const buttons = new ActionRowBuilder<ButtonBuilder>().addComponents(
    new ButtonBuilder().setCustomId(confirmId).setLabel("Add alt").setStyle(ButtonStyle.Danger),
    new ButtonBuilder().setCustomId(cancelId).setLabel("Cancel").setStyle(ButtonStyle.Secondary),
  );
  await interaction.editReply({
    components: [
      primaryContainer(`This user already has ${count} alts. Are you sure you'd like to add one more?`),
      buttons,
    ],
    flags: MessageFlags.IsComponentsV2,
  });

  const reply = await interaction.fetchReply();
  const cancelled = notice("Alt add cancelled.");
  try {
    const confirmation = await reply.awaitMessageComponent({
      componentType: ComponentType.Button,
      filter: button => button.user.id === interaction.user.id && [confirmId, cancelId].includes(button.customId),
      time: 60_000,
    });
    const confirmed = confirmation.customId === confirmId && await isModerator(confirmation);
    await confirmation.update(confirmed ? notice("Adding alt...") : cancelled);
    return confirmed;
  } catch {
    await interaction.editReply(cancelled).catch(() => null);
    return false;
  }
}

type AltResult = { status: "added" | "cancelled" } | { status: "failed"; reason: string };

async function addAlt(
  interaction: ChatInputCommandInteraction,
  id: string,
  { uuid, name }: { uuid: string; name: string },
): Promise<AltResult> {
  const primary = await appDb.getPlayerPrimaryUuid(id);
  if (!primary) return { status: "failed", reason: "That Discord user is not linked to a whitelisted Minecraft account." };
  if (primary === uuid) return { status: "failed", reason: `\`${name}\` is already <@${id}>'s primary Minecraft account.` };
  if (await appDb.getPlayerByMinecraftUuid(uuid)) {
    return { status: "failed", reason: `\`${name}\` is already linked as a primary Minecraft account.` };
  }

  const alts = await appDb.getPlayerAlts(id);
  if (alts.some(alt => alt.minecraft_uuid === uuid)) {
    return { status: "failed", reason: `\`${name}\` is already listed as an alt for <@${id}>.` };
  }
  if (await appDb.isAltUuidTaken(uuid)) return { status: "failed", reason: `\`${name}\` is already linked as an alt account.` };
  if (alts.length >= appDb.MAX_ALTS && !await confirmExtraAlt(interaction, alts.length)) return { status: "cancelled" };

  try {
    await appDb.addPlayerAlt(id, uuid, name);
    return { status: "added" };
  } catch {
    return { status: "failed", reason: "Unable to add that alt account. It may already be linked." };
  }
}

async function listAlts(id: string) {
  const alts = await appDb.getPlayerAlts(id);
  const title = `## Alt Accounts\n<@${id}> has`;
  if (!alts.length) return notice(`${title} no linked alt accounts.`);
  const lines = alts
    .sort((a, b) => a.created_at - b.created_at)
    .map((alt, index) => `${index + 1}. \`${alt.minecraft_username}\` (${alt.minecraft_uuid})`)
    .join("\n");
  return notice(`${title} ${alts.length} linked alt${alts.length === 1 ? "" : "s"}.\n\n${lines}`);
}

export default class AltCommand extends SlashCommand {
  constructor() {
    super("alt", "Manage linked Minecraft alt accounts", { guildOnly: true, cooldown: 5 });
  }

  async execute(interaction: ChatInputCommandInteraction) {
    const { guild, options } = interaction;
    if (!guild) {
      await interaction.reply(privateError("**Error!** This command can only be used in a server"));
      return;
    }
    await interaction.deferReply({ flags: MessageFlags.Ephemeral });
    const fail = async (text: string) => {
      await interaction.editReply(componentError(text));
    };
    if (!await isModerator(interaction)) return fail("**Missing permissions**");
    const action = options.getSubcommand(true);
    if (action !== "add" && action !== "remove" && action !== "list") return fail("**Error!** Unknown subcommand");
    const { id } = options.getUser("user", true);
    if (action === "list") {
      await interaction.editReply(await listAlts(id));
      return;
    }

    const username = options.getString("username", true).trim();
    if (action === "add" && !await guild.members.fetch(id).catch(() => null)) {
      return fail("**Error!** The specified Discord user is not in this server.");
    }
    const resolved = await resolveUsername(username);
    if (!resolved) return fail(`**Sorry**, the provided username: \`${username}\` is not a valid Minecraft Java username.`);
    const { name, uuid } = resolved;

    if (action === "add") {
      const result = await addAlt(interaction, id, resolved);
      if (result.status === "failed") return fail(`**Error!** ${result.reason}`);
      if (result.status === "cancelled") return; // The confirmation already shows the cancellation.
    } else if (!await appDb.removePlayerAlt(id, uuid)) {
      return fail(`**Error!** \`${name}\` is not listed as an alt for <@${id}>.`);
    }

    const log = action === "add" ? logAltAdded : logAltRemoved;
    const channel = await guild.channels.fetch(config.LOG_CHANNEL_ID).catch(() => null) as TextChannel | null;
    await channel?.send({ content: log(id, name, `${interaction.user}`), allowedMentions: { parse: [] } })
      .catch(() => null);
    await interaction.editReply(notice(action === "add"
      ? `## Alt Added\nAdded \`${name}\` as an alt for <@${id}>.`
      : `## Alt Removed\nRemoved \`${name}\` from <@${id}>'s linked alt accounts.`));
  }

  async build(): Promise<RESTPostAPIApplicationCommandsJSONBody> {
    const builder = new SlashCommandBuilder().setName(this.name).setDescription(this.description);
    const descriptions = {
      add: "Add a Minecraft alt account for a Discord user",
      list: "List a Discord user's linked Minecraft alts",
      remove: "Remove a Minecraft alt account from a Discord user",
    };
    for (const action of ["add", "list", "remove"] as const) {
      builder.addSubcommand(sub => {
        sub.setName(action).setDescription(descriptions[action])
          .addUserOption(opt => opt.setName("user").setRequired(true).setDescription(
            action === "list" ? "The Discord user to list alts for" : "The Discord user this alt belongs to",
          ));
        if (action !== "list") {
          sub.addStringOption(opt => opt.setName("username").setDescription("The alt's Minecraft Java username").setRequired(true));
        }
        return sub;
      });
    }
    return builder.setDefaultMemberPermissions(PermissionFlagsBits.ManageMessages).setDMPermission(false).toJSON();
  }
}
