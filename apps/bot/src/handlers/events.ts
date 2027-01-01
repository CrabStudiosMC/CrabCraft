import type { ClientEvents } from "discord.js";
import { client } from "../index.js";
import logger from "../utils/logger.js";
import autocomplete from "../events/AutocompleteInteraction.js";
import ButtonInteractionEvent from "../events/ButtonInteraction.js";
import onChannelDelete from "../events/ChannelDelete.js";
import chat from "../events/ChatInteraction.js";
import { registerGallery } from "../events/Gallery.js";
import MemberLeftEvent, { onMemberJoined } from "../events/MemberLeft.js";
import { onCreate, onDelete, onUpdate } from "../events/Counting.js";
import { onReaction } from "../events/Starboard.js";
import ModalInteractionEvent from "../events/ModalInteraction.js";
import ready from "../events/Ready.js";
import selectMenu from "../events/SelectMenuInteraction.js";

export type Subscribe = <K extends keyof ClientEvents>(
  name: string,
  event: K,
  listener: (...args: ClientEvents[K]) => void,
  once?: boolean,
) => void;

export function loadEvents() {
  const on: Subscribe = (name, event, listener, once) => {
    if (once) client.once(event, listener);
    else client.on(event, listener);
    logger.info(`> Loaded event ${name}`);
  };
  on("AutocompleteInteraction", "interactionCreate", autocomplete);
  on("ButtonInteraction", "interactionCreate", new ButtonInteractionEvent().execute);
  on("ChannelDelete", "channelDelete", onChannelDelete);
  on("ChatInteraction", "interactionCreate", chat);
  registerGallery(on);
  on("MemberJoined", "guildMemberAdd", onMemberJoined);
  on("MemberLeft", "guildMemberRemove", new MemberLeftEvent().execute);
  on("MessageCreate", "messageCreate", onCreate);
  on("MessageDelete", "messageDelete", onDelete);
  on("MessageReactionAdd", "messageReactionAdd", (r, u) => onReaction("add", r, u));
  on("MessageReactionRemove", "messageReactionRemove", (r, u) => onReaction("remove", r, u));
  on("MessageUpdate", "messageUpdate", (_, message) => onUpdate(message));
  on("ModalInteraction", "interactionCreate", new ModalInteractionEvent().execute);
  on("BotReady", "clientReady", ready, true);
  on("SelectMenuInteraction", "interactionCreate", selectMenu);
}
