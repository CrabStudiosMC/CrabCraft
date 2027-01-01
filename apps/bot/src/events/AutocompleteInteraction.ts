import type { Interaction } from "discord.js";
import { commands } from "../index.js";
import logger from "../utils/logger.js";

export default async function onAutocompleteInteraction(interaction: Interaction) {
  if (!interaction.isAutocomplete()) return;

  const command = commands.get(interaction.commandName);
  if (!command) return;

  try {
    await command.autocomplete?.(interaction);
  } catch (error) {
    logger.error(
      `Error in autocomplete for ${interaction.commandName}`,
      error,
    );
    // Best-effort: respond with nothing so the client doesn't hang.
    if (!interaction.responded) await interaction.respond([]).catch(() => {});
  }
}
