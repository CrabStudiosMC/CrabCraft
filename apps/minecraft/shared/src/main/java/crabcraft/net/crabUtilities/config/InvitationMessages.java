package crabcraft.net.crabUtilities.config;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;

/** Configurable invitation text with request-specific actions supplied by the server. */
public final class InvitationMessages {
    private InvitationMessages() {
    }

    public static Component render(MessageTemplates messages, String type, Component sender, long seconds,
                                   ClickEvent<?> accept, ClickEvent<?> decline) {
        return messages.render("invitations." + type,
                        Placeholder.component("sender", sender),
                        Placeholder.unparsed("seconds", Long.toString(seconds)))
                .appendNewline()
                .append(button(messages, "accept", accept))
                .append(Component.space())
                .append(button(messages, "decline", decline));
    }

    private static Component button(MessageTemplates messages, String action, ClickEvent<?> click) {
        return messages.render("invitations." + action)
                .clickEvent(click)
                .hoverEvent(messages.render("invitations." + action + "-hover"));
    }
}
