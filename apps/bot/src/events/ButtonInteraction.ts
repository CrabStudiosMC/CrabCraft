import {
  ActionRowBuilder,
  type Interaction,
  type ButtonInteraction,
  ComponentType,
  GuildMember,
  MessageFlags,
  ModalBuilder,
  OverwriteType,
  PermissionFlagsBits,
  PermissionsBitField,
  TextChannel,
  TextInputBuilder,
  TextInputStyle,
  type OverwriteResolvable,
} from "discord.js";
import { errorContainer, successContainer, successContainerWithThumbnail, primaryContainer, coloredContainer, logAccept, privateError, componentMessage, componentError } from "../utils/embeds.js";
import config from "../utils/config.js";
import { getModeratorRoleId, getSeasonAccess, isCouncilMember, isModerator } from "../utils/discordAccess.js";
import logger from "../utils/logger.js";
import { buildApplyButton, createApplicationChannelFor } from "../utils/applicationChannel.js";

import mysql, { findDiscordAccount } from "../utils/database.js";
import * as appDb from "../utils/appDb.js";
import { resolveUsername } from "../utils/mojang.js";
import { fetchPlayerInfractions } from "../utils/infractions.js";
import { CHANNEL_DELETE_DELAY_MS, TICKET_DELETE_DELAY_MS } from "../utils/constants.js";
import { saveTranscriptToLog } from "../utils/transcript.js";
import { applicationAcceptedMessage, disableApplicationButtons } from "../utils/applicationMessages.js";
import {
  buildChannelName,
  buildClosedNotice,
  buildClosedTicketButtons,
  buildDisabledClosedTicketButtons,
  buildInfractionEmbedMessage,
  buildReopenedNotice,
  getCategoryMeta,
  TICKET_INFRACTION_BUTTON_PREFIX,
} from "../utils/ticket.js";
import { beginTicketOpen } from "../utils/ticketFlow.js";
import { isUnknownChannelError } from "../utils/discordErrors.js";
import { withTicketLifecycleLock } from "../utils/ticketLifecycle.js";
import { buildDenyModal } from "../utils/denyReasons.js";
import {
  SEASON_PLAY_BUTTON_ID,
  SEASON_SETUP_ERROR,
  buildOpenTicketButton,
} from "../utils/seasonAccess.js";
import { buildApplicationModal } from "../utils/applicationForm.js";
import { CLAIM_ROLE_PREFIX, getClaimableRole } from "../utils/claimRole.js";

function intakeString(intake: unknown, key: string): string | null {
  if (typeof intake !== "object" || intake === null) return null;
  const value = (intake as Record<string, unknown>)[key];
  return typeof value === "string" && value.trim().length > 0
    ? value.trim()
    : null;
}

async function normalizeTicketChannelName(
  channel: TextChannel,
  ticket: appDb.Ticket,
): Promise<void> {
  const meta = getCategoryMeta(ticket.category);
  if (!meta) return;
  const name = buildChannelName(
    ticket.opener_discord_username,
    meta,
    ticket.id,
  );
  if (channel.name === name) return;
  await channel
    .setName(name)
    .catch((e) => logger.error("Ticket: failed to add id to channel name:", e));
}

function matchesTicketChannelId(
  channel: TextChannel,
  ticketId: number,
): boolean {
  const paddedId = String(ticketId).padStart(4, "0");
  return (
    channel.name.endsWith(`-${paddedId}`) ||
    channel.topic?.split("\n").includes(`- **Ticket ID**: #${paddedId}`) ===
      true
  );
}

async function setTicketChannelAccess(
  channel: TextChannel,
  ticket: appDb.Ticket,
  status: "open" | "closed",
): Promise<boolean> {
  const { ViewChannel, SendMessages, ReadMessageHistory, ManageMessages } =
    PermissionFlagsBits;
  const moderatorRoleId = await getModeratorRoleId(channel.guild.id);
  if (!moderatorRoleId) return false;
  const open = status === "open";
  const overwrites: OverwriteResolvable[] = [
    {
      id: channel.guild.roles.everyone.id,
      type: OverwriteType.Role,
      deny: [ViewChannel],
    },
    {
      id: moderatorRoleId,
      type: OverwriteType.Role,
      allow: [
        ViewChannel,
        ReadMessageHistory,
        ManageMessages,
        ...(open ? [SendMessages] : []),
      ],
      deny: open ? [] : [SendMessages],
    },
  ];
  if (open) {
    overwrites.push({
      id: ticket.opener_discord_id,
      type: OverwriteType.Member,
      allow: [ViewChannel, SendMessages, ReadMessageHistory],
    });
    if (
      ticket.category === "council" &&
      config.COUNCIL_ROLE_ID !== moderatorRoleId
    ) {
      overwrites.push({
        id: config.COUNCIL_ROLE_ID,
        type: OverwriteType.Role,
        allow: [ViewChannel, SendMessages, ReadMessageHistory, ManageMessages],
      });
    }
  }

  // Keep the bot's own access, including any explicit management permissions.
  const botId = channel.client.user.id;
  const botOverwrite = channel.permissionOverwrites.cache.get(botId);
  const botAccess = [ViewChannel, SendMessages, ReadMessageHistory];
  overwrites.push({
    id: botId,
    type: OverwriteType.Member,
    allow: new PermissionsBitField(botOverwrite?.allow).add(botAccess),
    deny: new PermissionsBitField(botOverwrite?.deny).remove(botAccess),
  });
  // Only an already open ticket can have invited participants. Never carry
  // over an old moderator role when reopening a closed ticket.
  if (open && ticket.status === "open") {
    const audienceIds = new Set(overwrites.map((overwrite) => overwrite.id));
    for (const overwrite of channel.permissionOverwrites.cache.values()) {
      if (!audienceIds.has(overwrite.id)) overwrites.push(overwrite);
    }
  }

  try {
    // One update removes every non-moderator grant without a partially hidden
    // channel or a queue of individual overwrite edits.
    await channel.permissionOverwrites.set(
      overwrites,
      open
        ? "Ticket reopened: participant access restored"
        : "Ticket closed: moderator access only",
    );
    return true;
  } catch (e) {
    logger.error(`Ticket: failed to set ${status} channel permissions:`, e);
    return false;
  }
}

async function hasActiveClosedTicketNotice(
  channel: TextChannel,
  ticketId: number,
): Promise<boolean> {
  const reopenId = `ticket_reopen:${ticketId}`;
  const deleteId = `ticket_delete:${ticketId}`;
  const [recent, pinned] = await Promise.all([
    channel.messages.fetch({ limit: 100 }),
    channel.messages.fetchPins(),
  ]);
  const messages = [
    ...recent.values(),
    ...pinned.items.map((item) => item.message),
  ];
  return messages.some((message) =>
    message.components.some((row) => {
      if (row.type !== ComponentType.ActionRow) return false;
      const enabledIds = row.components.flatMap((component) =>
        component.type === ComponentType.Button && !component.disabled
          ? [component.customId]
          : [],
      );
      return enabledIds.includes(reopenId) && enabledIds.includes(deleteId);
    }),
  );
}

async function postClosedTicketNotice(
  channel: TextChannel,
  ticketId: number,
  closedByDiscordId: string,
  deleteAtSeconds: number,
): Promise<boolean> {
  return Boolean(
    await channel
      .send({
        components: [
          buildClosedNotice(`<@${closedByDiscordId}>`, deleteAtSeconds),
          buildClosedTicketButtons(ticketId),
        ],
        allowedMentions: { parse: [] },
        flags: MessageFlags.IsComponentsV2,
      })
      .catch((e) => {
        logger.error("Ticket: failed to send closed notice:", e);
        return null;
      }),
  );
}

type ClosedTicketRepairResult = "closed" | "open" | "failed";

async function performClosedTicketRepair(
  channel: TextChannel,
  ticketId: number,
  fallbackCloserId: string,
): Promise<ClosedTicketRepairResult> {
  let ticket: appDb.Ticket | null;
  try {
    ticket = await appDb.getTicketById(ticketId);
  } catch (e) {
    logger.error("Ticket: failed to recheck closed state:", e);
    return "failed";
  }
  if (!ticket) return "failed";
  if (ticket.status === "open") {
    return (await setTicketChannelAccess(channel, ticket, "open"))
      ? "open"
      : "failed";
  }

  if (!(await setTicketChannelAccess(channel, ticket, "closed"))) return "failed";

  try {
    if (await hasActiveClosedTicketNotice(channel, ticket.id)) {
      return "closed";
    }
  } catch (e) {
    logger.error("Ticket: failed to verify closed controls:", e);
    return "failed";
  }

  if (ticket.delete_after == null) {
    logger.error("Ticket: closed row is missing its deletion deadline");
    return "failed";
  }

  const noticePosted = await postClosedTicketNotice(
    channel,
    ticket.id,
    ticket.closed_by_discord_id ?? fallbackCloserId,
    ticket.delete_after,
  );
  return noticePosted ? "closed" : "failed";
}

async function retireClosedTicketNotice(
  interaction: ButtonInteraction,
  ticketId: number,
): Promise<boolean> {
  try {
    const otherComponents = interaction.message.components.filter(
      (row) => row.type !== ComponentType.ActionRow,
    );
    await interaction.message.edit({
      components: [
        ...otherComponents,
        buildDisabledClosedTicketButtons(ticketId),
      ],
      flags: MessageFlags.IsComponentsV2,
    });
    return true;
  } catch (e) {
    logger.error("Ticket: failed to disable closed-notice buttons:", e);
  }

  try {
    await interaction.message.delete();
    return true;
  } catch (e) {
    logger.error("Ticket: failed to remove stale closed notice:", e);
    return false;
  }
}

async function followUpTicketError(
  interaction: ButtonInteraction,
  message: string,
): Promise<void> {
  await interaction.followUp(privateError(message));
}

type TicketAction = "ticket_close" | "ticket_reopen" | "ticket_delete";

async function changeTicket(interaction: ButtonInteraction, action: TicketAction, ticketId: number) {
  if (!Number.isFinite(ticketId)) return;
  const verb = action.slice("ticket_".length);
  if (action !== "ticket_close" && !await isModerator(interaction)) {
    await interaction.reply(privateError(`**Missing permissions:** only staff can ${verb} tickets.`));
    return;
  }

  if (action === "ticket_delete") {
    await interaction.deferReply({ flags: MessageFlags.Ephemeral });
    await interaction.editReply(componentMessage(primaryContainer("Deleting ticket… Saving the transcript before removing the channel.")));
  } else {
    await interaction.deferUpdate();
  }

  // Re-read under the per-ticket lock, including retries and stale notices.
  await withTicketLifecycleLock(ticketId, async () => {
    const fail = (reason: string) => followUpTicketError(interaction, reason);
    let ticket: appDb.Ticket | null;
    try {
      ticket = await appDb.getTicketById(ticketId);
    } catch (error) {
      logger.error(`Ticket: ${verb} lookup failed:`, error);
      return fail(`Failed to ${verb}. Please try again.`);
    }
    if (ticket && ticket.channel_id !== interaction.channelId) return fail("This button is not for this channel.");
    const channel = interaction.channel as TextChannel | null;
    if (!channel) return fail("Ticket channel not found.");

    if (action === "ticket_delete") {
      if (ticket && ticket.status !== "closed") return fail("This ticket is open and cannot be deleted.");
      if (!ticket && !matchesTicketChannelId(channel, ticketId)) return fail("Ticket not found.");
      return handleTicketDelete(interaction, channel, ticketId, ticket);
    }
    if (!ticket) return fail("Ticket not found.");
    if (action === "ticket_close" && interaction.user.id !== ticket.opener_discord_id &&
        !isCouncilMember(interaction) && !await isModerator(interaction)) {
      return fail("Only the ticket opener or staff can close this ticket.");
    }
    await normalizeTicketChannelName(channel, ticket);
    return action === "ticket_close"
      ? handleTicketClose(interaction, channel, ticket)
      : handleTicketReopen(interaction, channel, ticket);
  });
}

async function handleTicketClose(interaction: ButtonInteraction, ticketChannel: TextChannel, ticket: appDb.Ticket) {
  // The header's Close button intentionally stays attached and active. If a
  // previous close stopped after updating the DB, finish its Discord state.
  if (ticket.status === "closed") {
    const repaired = await performClosedTicketRepair(
      ticketChannel,
      ticket.id,
      interaction.user.id,
    );
    await interaction.followUp({
      components: [
        repaired === "closed"
          ? primaryContainer("Ticket closed.")
          : repaired === "open"
            ? primaryContainer(
                "This ticket was reopened while Close was running.",
              )
            : errorContainer(
                "This ticket is marked closed, but its Discord state could not be verified. Please try again.",
              ),
      ],
      flags: MessageFlags.IsComponentsV2 | MessageFlags.Ephemeral,
    });
    return;
  }

  const deleteAtSeconds = Math.floor(
    (Date.now() + TICKET_DELETE_DELAY_MS) / 1000,
  );
  const openOverwrites = [...ticketChannel.permissionOverwrites.cache.values()];

  // The conditional update makes simultaneous clicks safe across bot processes.
  try {
    const closed = await appDb.closeTicket(
      ticket.id,
      interaction.user.id,
      deleteAtSeconds,
    );
    if (!closed) {
      await followUpTicketError(
        interaction,
        "The ticket changed while it was closing. Please try again if it is still open.",
      );
      return;
    }
  } catch (e) {
    logger.error("Ticket: close DB update failed:", e);
    await followUpTicketError(interaction, "Failed to close. Please try again.");
    return;
  }

  // Finish permissions before exposing Delete so an immediate click does not
  // queue behind unfinished close updates. The bot retains explicit access.
  const accessRestricted = await setTicketChannelAccess(
    ticketChannel,
    ticket,
    "closed",
  );
  const noticePosted = accessRestricted && await postClosedTicketNotice(
    ticketChannel,
    ticket.id,
    interaction.user.id,
    deleteAtSeconds,
  );
  if (!noticePosted) {
    const reopened = await appDb.reopenTicket(ticket.id).catch((e) => {
      logger.error("Ticket: failed to roll back incomplete close:", e);
      return null;
    });
    let accessRestored = false;
    if (reopened) {
      try {
        await ticketChannel.permissionOverwrites.set(
          openOverwrites,
          "Ticket close failed: original access restored",
        );
        accessRestored = true;
      } catch (e) {
        logger.error("Ticket: failed to restore access after incomplete close:", e);
      }
    }
    await followUpTicketError(
      interaction,
      reopened
        ? accessRestored
          ? "Failed to finish closing the ticket, so it was left open. Please try again."
          : "The ticket is open, but its channel permissions could not be restored. Please contact a moderator."
        : "The ticket is closed, but its Discord state could not be completed.",
    );
    return;
  }
}

async function handleTicketReopen(interaction: ButtonInteraction, ticketChannel: TextChannel, ticket: appDb.Ticket) {
  // Another control may already have reopened this ticket. Retire the stale
  // notice and return a visible result instead of silently acknowledging it.
  if (ticket.status === "open") {
    if (!(await setTicketChannelAccess(ticketChannel, ticket, "open"))) {
      await followUpTicketError(
        interaction,
        "This ticket is open, but its channel permissions could not be restored. Check the bot permissions and try again.",
      );
      return;
    }
    const retired = await retireClosedTicketNotice(interaction, ticket.id);
    await interaction.followUp({
      components: [
        retired
          ? primaryContainer("This ticket is already open.")
          : errorContainer(
              "This ticket is open, but its stale controls could not be removed.",
            ),
      ],
      flags: MessageFlags.IsComponentsV2 | MessageFlags.Ephemeral,
    });
    return;
  }

  if (!(await setTicketChannelAccess(ticketChannel, ticket, "open"))) {
    await setTicketChannelAccess(ticketChannel, ticket, "closed");
    await followUpTicketError(
      interaction,
      "Failed to restore the ticket channel permissions, so it was left closed. Check the bot permissions and try again.",
    );
    return;
  }

  try {
    const reopened = await appDb.reopenTicket(ticket.id);
    if (!reopened) {
      await setTicketChannelAccess(ticketChannel, ticket, "closed");
      await followUpTicketError(
        interaction,
        "The ticket changed while it was reopening. Please try again.",
      );
      return;
    }
    ticket = reopened;
  } catch (e) {
    logger.error("Ticket: reopen failed:", e);
    await setTicketChannelAccess(ticketChannel, ticket, "closed");
    await followUpTicketError(interaction, "Failed to reopen. Please try again.");
    return;
  }

  // The header's attached Close button remains available for the next close.
  // If Discord rejects the edit, remove this separate notice so its stale
  // Reopen/Delete buttons cannot remain active.
  if (!(await retireClosedTicketNotice(interaction, ticket.id))) {
    await followUpTicketError(
      interaction,
      "The ticket reopened, but its old controls could not be disabled.",
    );
  }

  // Announce the reopen (without pinging the reopener).
  await ticketChannel
    .send({
      components: [buildReopenedNotice(`<@${interaction.user.id}>`)],
      allowedMentions: { parse: [] },
      flags: MessageFlags.IsComponentsV2,
    })
    .catch((e) => logger.error("Ticket: failed to send reopened notice:", e));
}

async function handleTicketDelete(
  interaction: ButtonInteraction, ticketChannel: TextChannel, ticketId: number, ticket: appDb.Ticket | null,
) {
  // Save the transcript to the ticket-log channel before deletion.
  try {
    const logChannel = (await interaction.guild?.channels
      .fetch(config.TICKET_LOG_CHANNEL_ID)
      .catch(() => null)) as TextChannel | null;
    if (logChannel) {
      await saveTranscriptToLog(ticketChannel, logChannel);
    }
  } catch (e) {
    logger.error("Ticket: transcript failed:", e);
  }

  try {
    await ticketChannel.delete(
      `Ticket #${ticketId} deleted by ${interaction.user.tag}`,
    );
  } catch (e) {
    if (!isUnknownChannelError(e)) {
      logger.error("Ticket: failed to delete channel:", e);
      await followUpTicketError(
        interaction,
        "Failed to delete the ticket channel. Please check the bot permissions and try again.",
      );
      return;
    }
  }

  if (ticket) {
    try {
      await appDb.deleteTicketRow(ticket.id);
    } catch (e) {
      logger.error("Ticket: failed to delete row:", e);
    }
  } else {
    logger.info(
      `Ticket: deleted orphaned channel ${ticketChannel.id} for ticket #${ticketId}`,
    );
  }

  await interaction.editReply(componentMessage(primaryContainer("Ticket deleted."))).catch((e) => logger.error("Ticket: failed to confirm deletion:", e));
}


async function openApplicationHub(interaction: ButtonInteraction) {
  const member = interaction.member as GuildMember | null;
  if (!member) {
    await interaction.reply({
      content: "Member information is missing. Please rejoin the server.",
      flags: MessageFlags.Ephemeral,
    });
    return;
  }

  await interaction.deferReply({ flags: MessageFlags.Ephemeral });

  // The whitelist database is the source of truth for membership; roles
  // can drift (manual changes, partial wipes).
  const alreadyMember = await findDiscordAccount(member.id).catch((e) => {
    logger.error("App hub: whitelist lookup failed:", e);
    return undefined;
  });
  if (alreadyMember) {
    await interaction.editReply(componentMessage(
      successContainer("## <:Crab:1397355651822256299> You're already in!\nYou're already a member of CrabCraft, so there's no need to apply again. Enjoy your stay!"),
    ));
    return;
  }

  // If they already have a live application channel, point them to it.
  const existing = await appDb
    .getApplicationChannelByApplicant(member.id)
    .catch(() => null);
  if (existing) {
    const existingChannel = await interaction.guild?.channels
      .fetch(existing.channel_id)
      .catch(() => null);
    if (existingChannel) {
      await interaction.editReply(componentMessage(
        primaryContainer(`You already have an open application channel: <#${existing.channel_id}>`),
      ));
      return;
    }
  }

  const channel = await createApplicationChannelFor(member);
  if (!channel) {
    await interaction.editReply(componentError("Sorry, I couldn't open an application channel. Please contact a moderator."));
    return;
  }

  await interaction.editReply(componentMessage(primaryContainer(`Your application channel is ready: <#${channel.id}>`)));
}

async function apply(interaction: ButtonInteraction) {
  const hasPending = await appDb.hasPendingApplication(interaction.user.id);
  if (hasPending) {
    await interaction.reply(privateError(
      "You've already submitted an application. Please wait for it to be reviewed, or use the **Edit Application** button to make changes.",
    ));
    return;
  }

  const currentSeason = await appDb.getCurrentSeason().catch(() => null);
  if (!currentSeason) {
    await interaction.reply(privateError("Applications are closed until a season is active."));
    return;
  }
  const applicationModal = buildApplicationModal(
    `application:${currentSeason.id}`,
    `${currentSeason.name} Application`.slice(0, 45),
  );

  await interaction.showModal(applicationModal);
}

async function claimRole(interaction: ButtonInteraction, isRoleClaim: boolean) {
  if (!interaction.inCachedGuild()) {
    await interaction.reply(privateError("**Error!** This button can only be used in a server."));
    return;
  }

  await interaction.deferReply({ flags: MessageFlags.Ephemeral });
  const { member, guild } = interaction;

  if (isRoleClaim) {
    const [roleId, postedSeason] = interaction.customId.slice(CLAIM_ROLE_PREFIX.length).split(":");
    const claim = roleId ? await getClaimableRole(guild, roleId) : null;
    if (!claim || (postedSeason && postedSeason !== claim.seasonId)) {
      await interaction.editReply("This role is no longer available to claim.");
      return;
    }
    const { role } = claim;
    if (member.roles.cache.has(role.id)) {
      await interaction.editReply("You already have this role.");
      return;
    }

    // The current season role uses the same whitelist checks as the season panel.
    if (claim.seasonId === null) {
      try {
        await member.roles.add(role, "Claimed via /claimrole");
      } catch (error) {
        logger.error(`Failed to grant claimed role ${roleId}:`, error);
        await interaction.editReply("I couldn't assign this role. Please contact a moderator.");
        return;
      }
      await interaction.editReply(`You now have the ${role} role.`);
      return;
    }
    return grantSeasonRole(interaction, { roleId: role.id, seasonId: claim.seasonId });
  }
  return grantSeasonRole(interaction);
}

async function grantSeasonRole(
  interaction: ButtonInteraction<"cached">,
  claim?: { roleId: string; seasonId: string },
) {
  const { member } = interaction;
  // Whitelisted = linked in the DiscordSRV database AND in our own
  // players table.
  const srvLinked = await findDiscordAccount(interaction.user.id).catch((e) => {
    logger.error("Season access: DiscordSRV lookup failed:", e);
    return undefined;
  });

  const link = srvLinked
    ? await appDb.getPlayerLink(interaction.user.id).catch((e) => {
        logger.error("Season access: player link lookup failed:", e);
        return null;
      })
    : null;

  if (!srvLinked || !link?.minecraft_uuid) {
    await interaction.editReply({
      components: [
        errorContainer(
          "There was an issue locating your Minecraft account. Please open a ticket.",
        ),
        buildOpenTicketButton(),
      ],
      flags: MessageFlags.IsComponentsV2,
    });
    return;
  }

  const season = await getSeasonAccess(interaction.guild);
  if (!season) {
    await interaction.editReply(componentError("**Error!** Season access isn't set up yet. Please try again later."));
    return;
  }
  const matchesSeason = claim
    ? claim.seasonId === season.id && claim.roleId === season.roleId
    : interaction.customId === `${SEASON_PLAY_BUTTON_ID}:${season.id}`;
  if (!matchesSeason) {
    await interaction.editReply(componentError(`This panel has expired. Please use the ${season.name} access panel.`));
    return;
  }

  try {
    await member.roles.add(season.roleId);
  } catch (e) {
    logger.error("Season access: failed to add season role:", e);
    await interaction.editReply(componentError("**Error!** Something went wrong while granting access. Please try again."));
    return;
  }

  const seasonName = season.name;
  await interaction.editReply({
    components: [
      successContainerWithThumbnail(
        link.minecraft_username
          ? `## You're in!\n\`${link.minecraft_username}\` is confirmed for ${seasonName}.`
          : `## You're in!\nYou're confirmed for ${seasonName}.`,
        `https://render.crafty.gg/3d/bust/${link.minecraft_uuid}`,
      ),
    ],
    flags: MessageFlags.IsComponentsV2,
  });
}

async function retryUsername(interaction: ButtonInteraction) {
  const retryModal = new ModalBuilder()
    .setCustomId("retry-application")
    .setTitle("Retry Minecraft Username");

  const minecraftUsername = new TextInputBuilder()
    .setCustomId("minecraft-username")
    .setLabel("Minecraft Username")
    .setPlaceholder("Steve")
    .setRequired(true)
    .setStyle(TextInputStyle.Short);

  retryModal.addComponents(
    new ActionRowBuilder<TextInputBuilder>().addComponents(minecraftUsername),
  );

  await interaction.showModal(retryModal);
}

async function policy(interaction: ButtonInteraction, action: "agree" | "disagree", seasonId: string) {
  const agreed = action === "agree";
  if (!(await appDb.setPolicyAgreed(interaction.user.id, agreed, seasonId))) {
    await interaction.reply({
      components: [errorContainer("This application is no longer pending for the current season."), buildApplyButton()],
      flags: MessageFlags.IsComponentsV2 | MessageFlags.Ephemeral,
    });
    return;
  }

  await interaction.update({
    components: [
      coloredContainer(
        `You have **${agreed ? "agreed" : "disagreed"}** to **CrabCraft's Griefing & Stealing Policy**`,
        agreed ? "Green" : "Red",
      ),
    ],
    flags: MessageFlags.IsComponentsV2,
  });
}

async function editApplication(interaction: ButtonInteraction, seasonId: string) {
  const application = await appDb.getPendingApplication(interaction.user.id, seasonId);
  if (!application?.season) {
    await interaction.reply({
      components: [errorContainer("This application can no longer be edited."), buildApplyButton()],
      flags: MessageFlags.IsComponentsV2 | MessageFlags.Ephemeral,
    });
    return;
  }

  const editModal = buildApplicationModal(
    `edit-application:${application.season}`,
    "Edit Application",
    {
      minecraftUsername: application.minecraft_username,
      age: application.age?.toString() ?? (application.age_met ? "17" : ""),
      joinReason: application.join_reason ?? "",
      aboutYou: application.about_you ?? "",
      referralSource: application.referral_source ?? "",
    },
  );

  await interaction.showModal(editModal);
}

async function acceptApplication(interaction: ButtonInteraction, detail: string, seasonId: string) {
  // Acknowledge up-front: the work below (Mojang lookup, MariaDB, role add)
  // can exceed the 3s window, and we post no visible reply on success.
  await interaction.deferUpdate();

  const logChannel = await interaction.guild?.channels
    .fetch(config.LOG_CHANNEL_ID).catch(() => null) as TextChannel | null;

  // Extract MC username from customId (V2) or fallback to embed fields (legacy)
  const minecraftUsername = detail ?? interaction.message.embeds[0]?.fields.find(
        (field) => field.name === "Minecraft Username",
      )?.value;

  if (!minecraftUsername) {
    await interaction.followUp(privateError("**Error!** Could not find the Minecraft username from the application."));
    return;
  }

  const appChannel = interaction.channel as TextChannel;
  const appRecord = await appDb
    .getApplicationChannelByChannelId(interaction.channelId ?? "")
    .catch(() => null);
  const applicantId = appRecord?.applicant_id;

  if (!applicantId) {
    await interaction.followUp(privateError("**Error!** Could not determine the applicant from the channel."));
    return;
  }

  const applicant = await interaction.guild?.members
    .fetch(applicantId)
    .catch(() => null);

  if (!applicant) {
    await interaction.followUp(privateError("**Error!** The applicant is no longer in the server."));
    return;
  }

  const application = await appDb.getPendingApplication(applicantId, seasonId);
  if (!application || application.minecraft_username !== minecraftUsername) {
    await interaction.followUp(privateError("This application is no longer pending for the current season."));
    return;
  }
  if (!application.policy_agreed) {
    await interaction.followUp(privateError("**Error!** The applicant hasn't agreed to the policy yet."));
    return;
  }

  const resolved = await resolveUsername(minecraftUsername);
  if (!resolved) {
    await interaction.followUp(privateError("**Error!** Failed to look up the Minecraft account. Please try again later."));
    return;
  }

  const UUID = resolved.uuid;
  const season = await getSeasonAccess(applicant.guild);
  if (!season || application.season !== season.id) {
    await interaction.followUp(privateError(season ? "This application belongs to a previous season." : SEASON_SETUP_ERROR));
    return;
  }

  // Atomic guard against a double-accept race (two mods clicking at the
  // same time): only the click that actually flips the application from
  // pending → accepted proceeds; the loser bails out here.
  const won = await appDb
    .acceptApplication(applicant.id, interaction.user.id, season.id, minecraftUsername)
    .catch(() => false);
  if (!won) {
    await interaction.followUp(privateError("This application has already been processed."));
    return;
  }

  try {
    await mysql.query(
      "INSERT INTO discordsrv_accounts (uuid, discord) VALUES (?, ?)",
      [UUID, applicantId],
    );
  } catch (error) {
    logger.error("Failed to insert whitelist record:", error);
    // Undo the accept-time status flip so a moderator can retry.
    await appDb.revertApplicationToPending(application.id).catch(() => null);
    await interaction.followUp(privateError("**Error!** Failed to add the user to the whitelist database. Please try again."));
    return;
  }

  await finishAcceptance(interaction, appChannel, logChannel, applicant, minecraftUsername, UUID, season);
}

async function finishAcceptance(
  interaction: ButtonInteraction,
  appChannel: TextChannel,
  logChannel: TextChannel | null | undefined,
  applicant: GuildMember,
  minecraftUsername: string,
  UUID: string,
  season: NonNullable<Awaited<ReturnType<typeof getSeasonAccess>>>,
) {
  if (logChannel) {
    await logChannel.send({
      content: logAccept(applicant.id, minecraftUsername, `${interaction.member}`),
      allowedMentions: { parse: [] },
    }).catch((e: unknown) => logger.error("Failed to send accept log:", e));
  }

  try {
    await applicant.roles.add(season.roleId);
  } catch (e) {
    logger.error("Failed to add current season role:", e);
    await interaction.followUp(privateError(
      `Whitelisted, but the ${season.name} role could not be granted. Check the bot's role permissions.`,
    )).catch(() => null);
  }

  // Claim the MC link in `players` now (not at submit), detaching
  // it from any prior owner. upsertUser handles the unique
  // constraint on players.minecraft_uuid in a transaction.
  try {
    await appDb.upsertUser({
      discordId: applicant.id,
      discordUsername: applicant.user.username,
      minecraftUsername: minecraftUsername,
      minecraftUuid: UUID,
    });
  } catch (e) {
    logger.error("Failed to upsert player on accept:", e);
  }

  try {
    await appChannel.send({
      content: applicationAcceptedMessage(applicant.id),
    });
  } catch (e) {
    logger.error("Failed to send acceptance message:", e);
  }

  if (logChannel) {
    await saveTranscriptToLog(appChannel, logChannel);
  }

  // Schedule deletion: the periodic + startup cleanup scans remove the
  // channel once this passes (restart-safe).
  const acceptDeleteAt = Math.floor((Date.now() + CHANNEL_DELETE_DELAY_MS) / 1000);
  await appDb
    .setApplicationChannelDeleteAfter(appChannel.id, acceptDeleteAt)
    .catch(() => null);

  await disableApplicationButtons(interaction.message);
}

async function openTicket(interaction: ButtonInteraction) {
  const category = interaction.customId.split(":")[1];
  const meta = getCategoryMeta(category);
  if (!meta) {
    await interaction.reply(privateError("Unknown ticket category."));
    return;
  }

  await beginTicketOpen(interaction, meta);
}

async function showInfraction(interaction: ButtonInteraction) {
  const [, ticketIdRaw, pageRaw] = interaction.customId.split(":");
  const ticketId = Number(ticketIdRaw);
  const page = Number(pageRaw);
  if (!Number.isFinite(ticketId) || !Number.isFinite(page)) return;

  await interaction.deferUpdate();

  const ticket = await appDb.getTicketById(ticketId);
  if (!ticket) {
    await interaction.followUp(privateError("Ticket not found."));
    return;
  }
  if (ticket.channel_id !== interaction.channelId) {
    await interaction.followUp(privateError("This button is not for this channel."));
    return;
  }

  const username =
    intakeString(ticket.intake, "resolved_minecraft_username") ??
    intakeString(ticket.intake, "mc_username");
  const uuid = intakeString(ticket.intake, "resolved_minecraft_uuid");
  if (!username || !uuid) {
    await interaction.followUp(privateError("Infraction history is unavailable for this ticket."));
    return;
  }

  const infractionInfo = await fetchPlayerInfractions(username, uuid, 25);
  const infractionMessage = buildInfractionEmbedMessage(
    ticket.id,
    infractionInfo,
    page,
  );
  if (!infractionMessage) {
    await interaction.followUp(privateError("Could not update the infraction panel."));
    return;
  }

  // The nav buttons live on the infraction embed message itself, so the
  // deferred update edits exactly that message in place.
  await interaction.editReply({
    embeds: infractionMessage.embeds,
    components: infractionMessage.components,
  });
}

async function applicationAction(interaction: ButtonInteraction) {
  const [action, detail, reviewSeason] = interaction.customId.split(":");
  const review = action === "app_accept" || action === "app_deny";
  if (!review && !["agree", "disagree", "edit_app"].includes(action) && interaction.customId !== "apply") return;
  let seasonId = review ? reviewSeason : detail;
  if (!seasonId && action !== "apply") {
    const original = await appDb.getLegacyApplicationSeason(interaction.channelId, interaction.message.createdTimestamp);
    if (!original) {
      await interaction.reply({
        components: [errorContainer("This application has expired."), ...(review ? [] : [buildApplyButton()])],
        flags: MessageFlags.IsComponentsV2 | MessageFlags.Ephemeral,
      });
      return;
    }
    seasonId = original;
  }

  if (review) {
    if (!await isModerator(interaction)) {
      await interaction.reply({ content: "Only moderators can do this.", flags: MessageFlags.Ephemeral });
      return;
    }
    if (action === "app_accept") return acceptApplication(interaction, detail, seasonId);
    await interaction.showModal(buildDenyModal(seasonId));
    return;
  }

  const record = await appDb.getApplicationChannelByChannelId(interaction.channelId ?? "").catch(() => null);
  if (record?.applicant_id !== interaction.user.id) {
    await interaction.reply(privateError("This button is not for you."));
    return;
  }
  if (action === "agree" || action === "disagree") return policy(interaction, action, seasonId);
  if (action === "edit_app") return editApplication(interaction, seasonId);
  return apply(interaction);
}

export default class ButtonInteractionEvent {
  async execute(interaction: Interaction) {
    if (!interaction.isButton() || interaction.guildId !== config.GUILD_ID || interaction.user.bot) return;
    const { customId } = interaction;
    if (customId === "app_hub_open") return openApplicationHub(interaction);
    if (customId === "retry-username") return retryUsername(interaction);
    if (customId.startsWith(CLAIM_ROLE_PREFIX)) return claimRole(interaction, true);
    const [action, detail] = customId.split(":");
    if (action === SEASON_PLAY_BUTTON_ID) return claimRole(interaction, false);
    if (customId.startsWith("ticket_open:")) return openTicket(interaction);
    if (customId.startsWith(`${TICKET_INFRACTION_BUTTON_PREFIX}:`)) return showInfraction(interaction);
    if (action === "ticket_close" || action === "ticket_reopen" || action === "ticket_delete") {
      return changeTicket(interaction, action, Number(detail));
    }
    return applicationAction(interaction);
  }
}
