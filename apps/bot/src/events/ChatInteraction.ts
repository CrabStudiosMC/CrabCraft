import { type Interaction } from "discord.js";
import { commands } from "../index.js";
import logger from "../utils/logger.js";
import { componentError, privateError } from "../utils/embeds.js";

const cooldowns = new Map<string, number>();

export default async function onChatInteraction(interaction: Interaction) {
  if (!interaction.isChatInputCommand()) return;

  const command = commands.get(interaction.commandName);

  if (!command) {
    logger.error(
      `Unknown command ${interaction.commandName} executed by ${interaction.user.username}`,
    );
    return;
  }

  if (command.options?.guildOnly && !interaction.guild)
    return void (await interaction.reply(componentError("**Error!** This command can only be used in a server")));

  if (command.options?.cooldown) {
    const key = `${command.name}:${interaction.user.id}`;
    const now = Date.now();
    const remaining = Math.ceil(((cooldowns.get(key) ?? 0) - now) / 1000);
    if (remaining > 0) {
      await interaction.reply(privateError(
        `**Slow down!** Please wait ${remaining} second${remaining !== 1 ? "s" : ""} before using this command again.`,
      ));
      return;
    }
    const delay = command.options.cooldown * 1000;
    const expiry = now + delay;
    cooldowns.set(key, expiry);
    setTimeout(() => {
      if (cooldowns.get(key) === expiry) cooldowns.delete(key);
    }, delay);
  }

  try {
    await command.execute(interaction);
  } catch (error) {
    logger.error(
      `Error executing command ${interaction.commandName} by ${interaction.user.username}`,
      error,
    );
  }
}
