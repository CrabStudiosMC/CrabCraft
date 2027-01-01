import type { Message, PartialMessage } from "discord.js";
import config from "../utils/config.js";
import logger from "../utils/logger.js";
import { parseNumberFromMessage } from "../utils/counting.js";
import { withCountingQueue } from "../utils/countingQueue.js";
import { markBotDeleted, wasBotDeleted } from "../utils/countingDeletes.js";
import { getCountingState, tryAdvanceCount } from "../utils/appDb.js";

function isCounting(message: Message | PartialMessage) {
  return !!config.COUNTING_CHANNEL_ID && message.channelId === config.COUNTING_CHANNEL_ID;
}

async function remove(message: Message) {
  markBotDeleted(message.id);
  await message.delete().catch(() => null);
}

async function count(message: Message, tag: string) {
  const state = await getCountingState(message.channelId);
  const current = state?.current_count ?? 0;
  if (state?.last_user_id === message.author.id) {
    logger.info(`${tag}: back-to-back from same user, deleting`);
    return remove(message);
  }

  let number = await parseNumberFromMessage(message);
  if (number === null && !message.attachments.size && /https?:\/\//.test(message.content ?? "")) {
    logger.info(`${tag}: waiting 2s for embed`);
    await new Promise(resolve => setTimeout(resolve, 2000));
    const refreshed = await message.fetch().catch(() => null);
    if (refreshed) number = await parseNumberFromMessage(refreshed);
  }

  if (number !== current + 1) {
    logger.info(`${tag}: parsed ${number} but expected ${current + 1}, deleting`);
    return remove(message);
  }
  if (!await tryAdvanceCount(message.channelId, current, message.author.id)) {
    logger.warn(`${tag}: lost race for ${number}, deleting`);
    return remove(message);
  }
  logger.info(`${tag}: accepted ${number}`);
}

async function restore(message: Message, action: "edit" | "delete", tag: string) {
  const state = await getCountingState(message.channelId);
  if (state?.last_user_id !== message.author.id) return;
  if (action === "edit") {
    const newer = await message.channel.messages.fetch({ after: message.id, limit: 100 }).catch(() => null);
    if (!newer || newer.some(candidate => !candidate.author.bot)) return;
  }

  const number = await parseNumberFromMessage(message);
  if (action === "edit") {
    if (number === state.current_count) return;
    await remove(message);
  } else if (number !== state.current_count) return;

  if (message.channel?.isSendable()) {
    await message.channel.send({ content: String(state.current_count), allowedMentions: { parse: [] } });
    logger.info(`${tag}: reposted ${state.current_count} after ${action}`);
  }
}

async function queue(message: Message, action: "create" | "edit" | "delete") {
  if (!message.author || message.author.bot) return;
  const tag = `[counting] ${message.author.username} (${message.id})`;
  const queued = await withCountingQueue(message.channelId, async () => {
    try {
      if (action === "create") await count(message, tag);
      else await restore(message, action, tag);
    } catch (error) {
      logger.error(`${tag}: ${action} failed:`, error);
    }
  });
  if (!queued && action !== "delete") {
    logger.warn(`${tag}: counting queue full, deleting`);
    await remove(message);
  }
}

export function onCreate(message: Message) {
  if (isCounting(message)) return queue(message, "create");
}

export async function onUpdate(updated: Message | PartialMessage) {
  if (!isCounting(updated) || updated.guildId !== config.GUILD_ID) return;
  const message = updated.partial ? await updated.fetch().catch(() => null) : updated;
  if (message) await queue(message, "edit");
}

export function onDelete(message: Message | PartialMessage) {
  if (!isCounting(message) || wasBotDeleted(message.id) || message.partial) return;
  return queue(message, "delete");
}
