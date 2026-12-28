package crabcraft.net.crabUtilities.velocity.moderation;

import crabcraft.net.crabUtilities.config.MessageTemplates;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

import static crabcraft.net.crabUtilities.moderation.ModerationMessages.*;
import static net.kyori.adventure.text.minimessage.tag.resolver.Placeholder.component;
import static net.kyori.adventure.text.minimessage.tag.resolver.Placeholder.unparsed;

final class PunishmentMessages {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());
    private final MessageTemplates messages;

    PunishmentMessages(MessageTemplates messages) {
        this.messages = messages;
    }

    static String date(long seconds) {
        return DATE.format(Instant.ofEpochSecond(seconds));
    }

    static String kind(Punishment p) {
        return p.ipBan() ? "ip-ban" : p.type();
    }

    static String action(Punishment p) {
        if (p.removedAt() == null) return kind(p);
        return switch (kind(p)) {
            case "warning" -> "unwarn";
            case "ip-ban" -> "unban-ip";
            default -> "un" + p.type();
        };
    }

    Component feedback(String key, TagResolver... values) {
        return messages.render("punishments.feedback." + key, values);
    }

    Component notice(Punishment p) {
        String key = "punishments." + kind(p);
        if (hasDuration(p)) key += p.expiresAt() == null ? ".permanent" : ".temporary";
        return messages.render(key, unparsed("reason", p.reason()), unparsed("id", Integer.toString(p.id())),
                unparsed("player", p.player()), unparsed("issued_at", date(p.createdAt())),
                remaining(p.expiresAt()), appeal(messages));
    }

    Component broadcast(Punishment p, String server) {
        boolean removed = p.removedAt() != null;
        boolean temporary = hasDuration(p) && p.expiresAt() != null;
        String action = (!removed && temporary ? "temp-" : "") + action(p);
        String length = temporary ? duration(p.expiresAt() - p.createdAt())
                : messages.get("punishments.staff.hover.permanent");
        String reason = removed ? p.removalReason() : p.reason();
        var staff = component("staff", name(removed ? p.removedBy() : p.staff()));
        var player = component("player", name(p.player()));
        var time = unparsed("duration", length);
        var id = unparsed("id", Integer.toString(p.id()));
        var origin = unparsed("server", server);
        var description = unparsed("reason", reason == null ? "" : reason);
        var count = unparsed("count", Integer.toString(p.banUuids().size()));
        Component statement = messages.render("punishments.staff." + action, staff, player, time, id, origin, description);
        Component accounts = p.banUuids().size() > 1
                ? messages.render("punishments.staff.accounts", count) : Component.empty();
        Component suffix = reason == null || reason.isBlank() ? Component.empty()
                : messages.render("punishments.staff.reason-suffix", description);
        Component message = messages.render("punishments.staff.format", component("action", statement),
                component("accounts", accounts), component("reason_suffix", suffix),
                staff, player, time, id, origin, description, count);
        if (removed) return message;

        String type = messages.get("punishments.types." + kind(p));
        Component hover = messages.render("punishments.staff.hover.title",
                unparsed("type", (temporary ? "Temp " : "") + type), id);
        if (p.type().equals("kick")) {
            hover = hover.appendNewline().append(messages.render("punishments.staff.hover.kick-reason", description));
        }
        if (hasDuration(p)) {
            hover = hover.appendNewline().append(messages.render("punishments.staff.hover.duration", time));
        }
        return message.hoverEvent(hover.appendNewline().append(messages.render("punishments.staff.hover.server", origin)));
    }

    private static boolean hasDuration(Punishment p) {
        return p.type().equals("ban") || p.type().equals("mute");
    }
}
