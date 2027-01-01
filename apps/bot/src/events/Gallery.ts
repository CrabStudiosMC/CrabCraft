import type { AnyThreadChannel, Channel, Message, PartialMessage } from "discord.js";
import type { Subscribe } from "../handlers/events.js";
import { markGalleryChannelDeleted } from "../utils/appDb.js";
import { getGalleryStorage } from "../utils/galleryStorage.js";
import {
  allocateGallerySyncRevision,
  getGalleryChannelConfig,
  isConfiguredGalleryThread,
  isGalleryParentChannel,
  queueGalleryPostDeletion,
  queueGalleryReactionSync,
  queueGalleryThreadSync,
  syncGalleryChannelTags,
} from "../utils/gallerySync.js";
import logger from "../utils/logger.js";

async function syncChannel(channel: Channel, action: "update" | "delete") {
  if (!getGalleryChannelConfig(channel.id) || !isGalleryParentChannel(channel)) return;
  try {
    const revision = await allocateGallerySyncRevision();
    if (action === "delete") {
      await markGalleryChannelDeleted(channel.id, Math.floor(Date.now() / 1000), revision);
    } else {
      getGalleryStorage(); // Never update tags without durable media storage.
      await syncGalleryChannelTags(channel, revision);
    }
  } catch (error) {
    logger.error(`[gallery] Failed to ${action} channel ${channel.id}: ${String(error)}`);
  }
}

type PostAction = "delete" | "reactions" | "sync" | "create";

async function syncPost(thread: AnyThreadChannel, action: PostAction) {
  try {
    if (action === "delete") {
      await queueGalleryPostDeletion(thread);
    } else if (isConfiguredGalleryThread(thread)) {
      if (action === "reactions") await queueGalleryReactionSync(thread);
      else await queueGalleryThreadSync(thread, { retryStarter: action === "create" });
    }
  } catch (error) {
    logger.error(`[gallery] Failed to process ${action} for ${thread.id}: ${String(error)}`);
  }
}

function starter(message: Message | PartialMessage, action: PostAction) {
  if (message.id === message.channelId && message.channel.isThread()) {
    return syncPost(message.channel, action);
  }
}

export function registerGallery(on: Subscribe) {
  on("GalleryChannelDelete", "channelDelete", c => syncChannel(c, "delete"));
  on("GalleryChannelUpdate", "channelUpdate", (_, c) => syncChannel(c, "update"));
  on("GalleryThreadCreate", "threadCreate", (t, created) => syncPost(t, created ? "create" : "sync"));
  on("GalleryThreadUpdate", "threadUpdate", (_, t) => syncPost(t, "sync"));
  on("GalleryThreadDelete", "threadDelete", t => syncPost(t, "delete"));
  on("GalleryMessageCreate", "messageCreate", m => starter(m, "create"));
  on("GalleryMessageUpdate", "messageUpdate", (_, m) => starter(m, "sync"));
  on("GalleryMessageDelete", "messageDelete", m => starter(m, "delete"));
  on("GalleryMessageDeleteBulk", "messageDeleteBulk", (messages, channel) => {
    if (channel.isThread() && messages.has(channel.id)) return syncPost(channel, "delete");
  });
  on("GalleryMessageReactionAdd", "messageReactionAdd", r => starter(r.message, "reactions"));
  on("GalleryMessageReactionRemove", "messageReactionRemove", r => starter(r.message, "reactions"));
  on("GalleryMessageReactionRemoveEmoji", "messageReactionRemoveEmoji", r => starter(r.message, "reactions"));
  on("GalleryMessageReactionRemoveAll", "messageReactionRemoveAll", m => starter(m, "reactions"));
}
