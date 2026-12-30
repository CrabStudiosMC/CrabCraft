import {
  ActionRowBuilder,
  ButtonBuilder,
  ButtonStyle,
} from "discord.js";

export const SEASON_PLAY_BUTTON_ID = "season-play";
export const SEASON_SETUP_ERROR = "Check the current season and its Discord role in Admin → Seasons.";

/** Reusable season access panel posted via /admin send. */
export function buildSeasonAccessMessage(season: { id: string; name: string; roleId: string }) {
  const content = `## <:Crab:1397355651822256299> ${season.name} access

Hey @everyone!

If your Minecraft account is already linked and whitelisted, click **Play this season** below to get the <@&${season.roleId}> role. If we can't find your account, the button will offer to open a ticket.

### Deep Freeze
Once the server upgrades, use **Minecraft Java Edition 26.4.1** to join. Check that your mods and resource packs support that version before switching.

Heading into an ice cave? Bring leather armour for protection against freezing and watch your step on brittle ice.

~ <:Crabby:1523297819048415383> **Crabby**`;

  return {
    content,
    components: [buildSeasonAccessButton(season.id)],
  };
}

function buildSeasonAccessButton(seasonId: string): ActionRowBuilder<ButtonBuilder> {
  return new ActionRowBuilder<ButtonBuilder>().addComponents(
    new ButtonBuilder()
      .setCustomId(`${SEASON_PLAY_BUTTON_ID}:${seasonId}`)
      .setLabel("Play this season")
      .setStyle(ButtonStyle.Primary),
  );
}

/**
 * "Open ticket" fallback shown when we can't locate the clicker's Minecraft
 * account. Reuses the existing general-ticket flow (no intake questions, the
 * ticket opens straight away).
 */
export function buildOpenTicketButton(): ActionRowBuilder<ButtonBuilder> {
  return new ActionRowBuilder<ButtonBuilder>().addComponents(
    new ButtonBuilder()
      .setCustomId("ticket_open:general")
      .setLabel("Open ticket")
      .setStyle(ButtonStyle.Secondary),
  );
}
