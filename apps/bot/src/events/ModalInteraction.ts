import config from "../utils/config.js";
import { isModerator } from "../utils/discordAccess.js";
import { errorContainer, primaryContainer, logAutoReject, logDeny, privateError, componentError, componentMessage } from "../utils/embeds.js";
import logger from "../utils/logger.js";
import {
  type GuildMember,
  type Interaction,
  type ModalSubmitInteraction,
  type TextChannel,
  ButtonBuilder,
  ButtonStyle,
  ActionRowBuilder,
  ContainerBuilder,
  SectionBuilder,
  ThumbnailBuilder,
  MessageFlags,
} from "discord.js";

import mysql from "../utils/database.js";
import * as appDb from "../utils/appDb.js";
import { storeRetry, getRetry, type FullAppData } from "../utils/retryStore.js";
import { resolveUsername } from "../utils/mojang.js";
import { CHANNEL_DELETE_DELAY_MS } from "../utils/constants.js";
import { saveTranscriptToLog } from "../utils/transcript.js";
import {
  applicationDeniedMessage,
  disableApplicationButtons,
} from "../utils/applicationMessages.js";
import {
  fetchPlayerInfractions,
  type TicketInfractionInfo,
} from "../utils/infractions.js";
import {
  getCategoryMeta,
  getPlayerInfo,
  type EvidenceFile,
} from "../utils/ticket.js";
import {
  replyIfTicketLimitReached,
  openTicket,
} from "../utils/ticketFlow.js";
import {
  DENY_REASON_CUSTOM_ID,
  DENY_REASON_PRESET_SELECT_ID,
  resolveDenyReason,
} from "../utils/denyReasons.js";
import {
  APPLICATION_QUESTIONS,
  parseApplicantAge,
} from "../utils/applicationForm.js";

/** Build a retry button row for invalid usernames. */
function retryButtonRow(customId: string) {
  return new ActionRowBuilder<ButtonBuilder>().addComponents(
    new ButtonBuilder()
      .setCustomId(customId)
      .setLabel("Retry Username")
      .setStyle(ButtonStyle.Primary),
  );
}

/**
 * Buttons shown on the application-submitted message: Accept / Deny (staff)
 * and Edit Application (applicant). Keep the season on every action.
 */
function buildApplicationActionRow(
  minecraftUsername: string,
  seasonId: string,
): ActionRowBuilder<ButtonBuilder> {
  return new ActionRowBuilder<ButtonBuilder>().addComponents(
    new ButtonBuilder()
      .setCustomId(`app_accept:${minecraftUsername}:${seasonId}`)
      .setLabel("Accept")
      .setStyle(ButtonStyle.Success),
    new ButtonBuilder()
      .setCustomId(`app_deny:${minecraftUsername}:${seasonId}`)
      .setLabel("Deny")
      .setStyle(ButtonStyle.Danger),
    new ButtonBuilder()
      .setCustomId(`edit_app:${seasonId}`)
      .setLabel("Edit Application")
      .setStyle(ButtonStyle.Secondary)
      .setEmoji("✏️"),
  );
}

function readAnswers({ fields }: ModalSubmitInteraction, seasonId: string): FullAppData | null {
  const age = parseApplicantAge(fields.getTextInputValue("age"));
  if (age === null) return null;
  return {
    type: "full", seasonId, age,
    joinReason: fields.getTextInputValue("join-reason"),
    aboutYou: fields.getTextInputValue("about-you"),
    referralSource: fields.getStringSelectValues("referral-source")[0] ?? "",
  };
}

function applicationData(answers: FullAppData, minecraftUsername: string, minecraftUuid: string) {
  const { age, joinReason, aboutYou, referralSource } = answers;
  return { minecraftUsername, minecraftUuid, age, ageMet: true, joinReason, aboutYou, referralSource: referralSource || undefined };
}

function submission(data: ReturnType<typeof applicationData>, season: string, edited: boolean) {
  const { minecraftUsername, minecraftUuid, age, joinReason, aboutYou, referralSource } = data;
  const fields = [
    `**${APPLICATION_QUESTIONS.age}**\n${age}`,
    `**${APPLICATION_QUESTIONS.joinReason}**\n${joinReason}`,
    `**${APPLICATION_QUESTIONS.aboutYou}**\n${aboutYou}`,
  ];
  if (referralSource)
    fields.push(`**${APPLICATION_QUESTIONS.referralSource}**\n${referralSource}`);

  const title = edited ? "Application Submitted (Edited)" : "Application Submitted";
  const section = new SectionBuilder()
    .addTextDisplayComponents(td => td.setContent(`## ${title}\n**Minecraft Username**\n${minecraftUsername}`))
    .setThumbnailAccessory(new ThumbnailBuilder().setURL(`https://api.mineatar.io/body/full/${minecraftUuid}?scale=12`));
  const container = new ContainerBuilder()
    .addSectionComponents(section)
    .addTextDisplayComponents(td => td.setContent(fields.join("\n\n")));
  return {
    components: [container, buildApplicationActionRow(minecraftUsername, season)],
    flags: MessageFlags.IsComponentsV2 as const,
  };
}

async function clearSource(interaction: ModalSubmitInteraction) {
  await interaction.message?.delete().catch(() => null);
  await interaction.deleteReply().catch(() => null);
}

type Submission = { kind: "new"; seasonId: string } | { kind: "retry" };

async function submitApplication(interaction: ModalSubmitInteraction, source: Submission) {
  const retry = source.kind === "retry";
  if (!retry && !interaction.member) {
    await interaction.reply(componentError("Member information is missing. Please rejoin the server."));
    return;
  }
  // Acknowledge before consuming the retry or starting any remote request.
  if (retry) await interaction.deferReply({ flags: MessageFlags.Ephemeral });
  const answers = retry ? getRetry(interaction.user.id) : readAnswers(interaction, source.seasonId);
  if (answers?.type !== "full") {
    if (retry) await interaction.editReply(componentError("Your saved application answers are unavailable. Please start a new application."));
    else await interaction.reply(privateError("Please enter your age as a whole number."));
    return;
  }
  if (!retry) await interaction.deferReply({ flags: MessageFlags.Ephemeral });

  const channel = interaction.channel as TextChannel;
  const log = await (interaction.member as GuildMember).guild.channels
    .fetch(config.LOG_CHANNEL_ID).catch(() => null) as TextChannel | null;
  if (answers.age < 17) {
    await channel.send(componentError("**Sorry**, you must be 17 or older to join CrabCraft."));
    await clearSource(interaction);
    await log?.send({
      content: logAutoReject(interaction.user.id, "Age requirement not met (must be 17+)"),
      allowedMentions: { parse: [] },
    }).catch(() => null);
    return;
  }

  const username = interaction.fields.getTextInputValue("minecraft-username");
  const resolved = await resolveUsername(username);
  if (!resolved) {
    storeRetry(interaction.user.id, answers);
    const instruction = retry ? "try again" : "try a different username";
    const error = errorContainer(
      `**Sorry**, the provided username: \`${username}\` is not a valid Minecraft Java username.\n\nClick below to ${instruction}.`,
    );
    await channel.send({ components: [error, retryButtonRow("retry-username")], flags: MessageFlags.IsComponentsV2 });
    return clearSource(interaction);
  }
  await saveApplication(interaction, log, answers.seasonId, applicationData(answers, username, resolved.uuid));
}

async function editApplication(interaction: ModalSubmitInteraction, seasonId: string) {
  await interaction.deferReply({ flags: MessageFlags.Ephemeral });
  const application = await appDb.getPendingApplication(interaction.user.id, seasonId);
  if (!application?.season) {
    await interaction.editReply(componentError("Your application can no longer be edited."));
    return;
  }
  const answers = readAnswers(interaction, seasonId);
  if (!answers || answers.age < 17) {
    await interaction.editReply(componentError(answers
      ? "You must be 17 or older to join CrabCraft."
      : "Please enter your age as a whole number."));
    return;
  }
  const minecraftUsername = interaction.fields.getTextInputValue("minecraft-username");
  // Validate MC username
  const resolved = await resolveUsername(minecraftUsername);
  if (!resolved) {
    await interaction.editReply(componentError(
      `**Sorry**, the provided username: \`${minecraftUsername}\` is not a valid Minecraft Java username.`,
    ));
    return;
  }

  const data = applicationData(answers, minecraftUsername, resolved.uuid);
  try {
    const updated = await appDb.updateApplication(interaction.user.id, application.season, data);
    if (!updated) {
      await interaction.editReply(componentError("Your application can no longer be edited."));
      return;
    }
    await appDb.upsertUser({
      discordId: interaction.user.id,
      discordUsername: interaction.user.username,
    });
  } catch (e) {
    logger.error("Failed to update application in database:", e);
    await interaction.editReply(componentError("**Error!** Failed to update your application. Please contact a moderator."));
    return;
  }

  if (interaction.isFromMessage()) {
    await interaction.message.edit(submission(data, application.season, true));
    await interaction.deleteReply().catch(() => null);
  } else {
    await interaction.editReply(componentMessage(primaryContainer("Your application has been updated.")));
  }
}

function optionalField<T>(read: () => T) {
  try {
    return read();
  } catch {
    return undefined;
  }
}

async function ticketIntake(interaction: ModalSubmitInteraction, category: string) {
  const meta = getCategoryMeta(category);
  if (!meta) {
    await interaction.reply(privateError("Unknown ticket category."));
    return;
  }

  // Re-check the rate limit (the user might have opened another since clicking).
  if (await replyIfTicketLimitReached(interaction, meta)) return;

  // Defer with the Components V2 flag so the follow-up editReply containers
  // render. The flag is fixed at message creation and cannot be added later.
  await interaction.deferReply({
    flags: MessageFlags.Ephemeral | MessageFlags.IsComponentsV2,
  });

  // Collect intake field values.
  const intake: Record<string, string> = {};
  for (const field of meta.fields) {
    const value = optionalField(() => interaction.fields.getTextInputValue(field.id).trim());
    if (value) intake[field.id] = value;
  }

  const missingRequired = meta.fields
    .filter((field) => field.required && !intake[field.id])
    .map((field) => field.display);
  if (missingRequired.length > 0) {
    await interaction.editReply(componentError(
      `**Missing required field.** Please reopen the form and complete: ${missingRequired.join(", ")}.`,
    ));
    return;
  }

  const uploadId = meta.fileField?.id;
  const files = uploadId ? optionalField(() => interaction.fields.getUploadedFiles(uploadId)) : null;
  const evidenceFiles: EvidenceFile[] = Array.from(files?.values() ?? [], file => ({
    url: file.url, name: file.name ?? "file", contentType: file.contentType ?? null,
  }));
  const player = await getPlayerInfo(interaction.user.id, interaction.user.tag);

  // Only use the verified link for appeals. A typed name cannot establish ownership.
  let ticketInfractionInfo: TicketInfractionInfo | null = null;
  if (meta.category === "appeal") {
    const { minecraftUuid: uuid } = player;
    const username = player.minecraftUsername ?? interaction.user.username;
    if (uuid) {
      intake.resolved_minecraft_username = username;
      intake.resolved_minecraft_uuid = uuid;
      ticketInfractionInfo = await fetchPlayerInfractions(username, uuid, 25);
    } else {
      ticketInfractionInfo = {
        username, uuid: null, infractions: null,
        error: "no verified Minecraft account is linked to this Discord user",
      };
    }
  }
  await openTicket({ interaction, meta, player, intake, evidenceFiles, ticketInfractionInfo });
}

async function denyApplication(interaction: ModalSubmitInteraction, denialSeason: string) {
  if (!(await isModerator(interaction))) {
    await interaction.reply({
      content: "Only moderators can do this.",
      flags: MessageFlags.Ephemeral,
    });
    return;
  }
  // Acknowledge without a visible reply; disabling the buttons + the
  // denial message in the channel is the confirmation. (The deny modal is
  // always shown from the Deny button, so it is from a message.)
  if (!interaction.isFromMessage()) return;
  await interaction.deferUpdate();

  const reason = resolveDenyReason(
    optionalField(() => interaction.fields.getStringSelectValues(DENY_REASON_PRESET_SELECT_ID)[0]),
    optionalField(() => interaction.fields.getTextInputValue(DENY_REASON_CUSTOM_ID)) ?? "",
  );
  const appChannel = interaction.channel as TextChannel;
  const denyRecord = await appDb
    .getApplicationChannelByChannelId(interaction.channelId ?? "")
    .catch(() => null);

  if (!interaction.guild) return;
  const applicantId = denyRecord?.applicant_id;
  const denied = applicantId
    ? await appDb.denyApplication(applicantId, reason, interaction.user.id, denialSeason)
      .catch((error) => {
        logger.error("Failed to deny application:", error);
        return null;
      })
    : null;
  if (!denied || !applicantId) {
    await interaction.followUp(privateError("Could not deny this application. Check that it is pending for the current season."));
    return;
  }
  const logChannel = await interaction.guild.channels
    .fetch(config.LOG_CHANNEL_ID)
    .catch(() => null) as TextChannel | null;

  await disableApplicationButtons(interaction.message);

  try {
    await appChannel.send({
      content: applicationDeniedMessage(reason),
    });
  } catch (e) {
    logger.error("Failed to send denial message:", e);
  }

  if (logChannel) {
    await logChannel.send({
      content: logDeny(applicantId, denied.minecraftUsername, reason, `${interaction.user}`),
      allowedMentions: { parse: [] },
    }).catch(() => null);
    await saveTranscriptToLog(appChannel, logChannel);
  }

  // Schedule deletion: the periodic + startup cleanup scans remove the
  // channel once this passes (restart-safe).
  const denyDeleteAt = Math.floor((Date.now() + CHANNEL_DELETE_DELAY_MS) / 1000);
  await appDb
    .setApplicationChannelDeleteAfter(appChannel.id, denyDeleteAt)
    .catch(() => null);
}

async function saveApplication(
  interaction: ModalSubmitInteraction,
  logChannel: TextChannel | null,
  seasonId: string,
  data: ReturnType<typeof applicationData>,
) {
  const channel = interaction.channel as TextChannel;

  const currentSeason = await appDb.getCurrentSeason().catch(() => null);
  if (!currentSeason || seasonId !== currentSeason.id) {
    await interaction.editReply(componentError("This season is no longer active. Open a new application for the current season."));
    return;
  }

  // Check MariaDB (already whitelisted)
  const mysqlRows = await mysql.query(
    "SELECT * FROM discordsrv_accounts WHERE uuid = ? OR discord = ?",
    [data.minecraftUuid, interaction.user.id],
  );

  if (mysqlRows.length > 0) {
    await interaction.editReply(componentError("**Error!** You are already a member of CrabCraft."));
    if (logChannel) {
      await logChannel.send({
        content: logAutoReject(interaction.user.id, "Already a member"),
        allowedMentions: { parse: [] },
      }).catch(() => null);
    }
    return;
  }

  // Only acceptance claims the Minecraft link. Save before posting the two replacement messages.
  const user = { discordId: interaction.user.id, discordUsername: interaction.user.username };
  try {
    await appDb.upsertUser(user);
    await appDb.createApplication({ ...user, ...data, season: currentSeason.id });
  } catch (error) {
    logger.error("Failed to persist application to database:", error);
    await interaction.editReply(componentError("**Error!** Failed to save your application. Please contact a moderator."));
    return;
  }

  const submittedMessage = await channel
    .send(submission(data, currentSeason.id, false))
    .catch((e) => {
      logger.error("Failed to send application message:", e);
      return null;
    });

  if (!submittedMessage) {
    await interaction.editReply(componentError(
      "Your application was saved, but I couldn't post it in this channel. Please contact a moderator.",
    ));
    return;
  }

  // Policy message — sent as a reply to the application-submitted message.
  const policyContainer = primaryContainer(
    "## CrabCraft's Griefing & Stealing Policy\n**Just before we review your application, we need to ensure that you understand our policy on stealing.**\n\nWe have a zero tolerance policy towards stealing. If you steal from another player, you will be banned from the server.\nAll block interactions are logged, and all players are able to look into chest logs. This means any stealing will be traced back to the offending player.",
  );
  const policyRow = new ActionRowBuilder<ButtonBuilder>().addComponents(
    new ButtonBuilder()
      .setCustomId(`agree:${currentSeason.id}`)
      .setLabel("I Agree")
      .setStyle(ButtonStyle.Success),
    new ButtonBuilder()
      .setCustomId(`disagree:${currentSeason.id}`)
      .setLabel("I Disagree")
      .setStyle(ButtonStyle.Danger),
  );

  const policyMessage = await channel
    .send({
      components: [policyContainer, policyRow],
      flags: MessageFlags.IsComponentsV2,
      reply: {
        messageReference: submittedMessage.id,
        failIfNotExists: false,
      },
    })
    .catch((e) => {
      logger.error("Failed to send policy message:", e);
      return null;
    });

  if (!policyMessage) {
    await interaction.editReply(componentError(
      "Your application was saved, but I couldn't post the policy agreement. Please contact a moderator.",
    ));
    return;
  }

  // Keep the welcome/retry message until both replacement messages exist.
  await clearSource(interaction);
}

export default class ModalInteractionEvent {
  async execute(interaction: Interaction) {
    if (!interaction.isModalSubmit() || interaction.guildId !== config.GUILD_ID) return;
    const [action, detail, denialSeason] = interaction.customId.split(":");
    if (((action === "application" || action === "edit-application") && !detail)
        || (action === "deny_modal" && !denialSeason)) {
      await interaction.reply(privateError("This form has expired. Open it again to continue."));
      return;
    }
    if (action === "application") return submitApplication(interaction, { kind: "new", seasonId: detail });
    if (interaction.customId === "retry-application") return submitApplication(interaction, { kind: "retry" });
    if (action === "edit-application") return editApplication(interaction, detail);
    if (action === "deny_modal") return denyApplication(interaction, denialSeason);
    if (interaction.customId.startsWith("ticket_modal:")) return ticketIntake(interaction, detail);
  }
}
