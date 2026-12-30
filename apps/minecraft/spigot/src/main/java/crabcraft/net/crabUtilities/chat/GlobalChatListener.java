package crabcraft.net.crabUtilities.chat;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/**
 * Captures player chat on servers where global chat is enabled: formats the
 * line, delivers it locally, and syncs it across the network.
 *
 * <p>At {@code HIGHEST}, global chat removes the vanilla viewers without
 * cancelling the event, while local formatting is sanitised. Global delivery
 * waits until {@code MONITOR} so moderation handlers can cancel the event.
 */
public class GlobalChatListener implements Listener {

    private final GlobalChatService service;

    public GlobalChatListener(GlobalChatService service) {
        this.service = service;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        if (service.isEnabled()) {
            // Suppress vanilla delivery while leaving cancellation available to
            // later moderation handlers at the same priority.
            event.viewers().clear();
            return;
        }
        String rawMessage = PlainTextComponentSerializer.plainText().serialize(event.message());
        event.message(SafeChatMiniMessage.deserialize(rawMessage));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onAcceptedChat(AsyncChatEvent event) {
        if (!service.isEnabled()) return;
        String visibleMessage = PlainTextComponentSerializer.plainText()
                .serialize(event.message());
        service.handleLocalChat(event.getPlayer().getUniqueId(), visibleMessage);
    }
}
