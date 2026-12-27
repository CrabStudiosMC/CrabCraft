package crabcraft.net.crabUtilities.velocity.moderation;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

import static crabcraft.net.crabUtilities.moderation.ModerationMessages.*;
import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.GRAY;

public final class PunishmentMessages {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());

    private PunishmentMessages() {}

    static String date(long seconds) {
        return DATE.format(Instant.ofEpochSecond(seconds));
    }

    public static Component error(String text) {
        return Component.text(text, TextColor.color(0xF43F5E));
    }

    public static Component notice(Punishment p) {
        boolean permanent = p.expiresAt() == null;
        String title = switch (p.type()) {
            case "warning" -> "You've received a warning from the moderators.";
            case "kick" -> "You were kicked from CrabCraft";
            case "mute" -> "You've been muted.";
            case "ban" -> (p.ipBan() ? "This IP address is " : "You're ")
                    + (permanent ? "permanently" : "temporarily") + " banned from CrabCraft";
            default -> throw new IllegalArgumentException("Unknown punishment " + p.type());
        };
        var message = Component.text().append(heading(title)).append(text("\n" + p.reason(), PEACH));
        switch (p.type()) {
            case "kick" -> message.append(text("\n\nYou can rejoin when you're ready.", GRAY));
            case "mute" -> message.append(Component.newline()).append(muteRestriction(p.expiresAt(), false));
            case "ban" -> {
                message.append(text("\n\n"));
                if (!permanent) {
                    message.append(text(p.ipBan() ? "The ban ends in " : "You can rejoin in ", GRAY))
                            .append(text(duration(p.expiresAt() - Instant.now().getEpochSecond()), PEACH))
                            .append(text(".\n", GRAY));
                }
                message.append(text("A moderator issued this ban on ", GRAY)).append(text(date(p.createdAt()), PEACH))
                        .append(text(".\n\n" + (p.ipBan() ? "Sharing a connection?" : "Want us to review it?")
                                + " Open a ticket at\ndiscord.crabcraft.net and include ban ", GRAY))
                        .append(punishmentId(p.id())).append(text(".", GRAY));
            }
        }
        return message.build();
    }

    public static Component broadcast(Punishment p, String server) {
        boolean removed = p.removedAt() != null;
        boolean temporary = p.expiresAt() != null;
        record Action(String name, String verb, String undo) {}
        Action action = switch (p.type()) {
            case "ban" -> p.ipBan()
                    ? new Action("IP Ban", temporary ? "banned" : "permanently banned", "lifted the IP ban on")
                    : new Action("Ban", "banned", "unbanned");
            case "mute" -> new Action("Mute", "muted", "unmuted");
            case "warning" -> new Action("Warning", "warned", "removed");
            case "kick" -> new Action("Kick", "kicked", "");
            default -> throw new IllegalArgumentException("Unknown punishment " + p.type());
        };
        var message = Component.text().append(name(removed ? p.removedBy() : p.staff()))
                .append(text(" " + (removed ? action.undo() : action.verb()) + " ", GRAY)).append(name(p.player()));
        boolean hasDuration = p.type().equals("ban") || p.type().equals("mute");
        String length = temporary ? duration(p.expiresAt() - p.createdAt()) : "forever";
        if (removed && p.type().equals("warning")) message.append(text("'s warning", GRAY));
        if (!removed && hasDuration) {
            if (p.ipBan()) message.append(text("'s IP address", GRAY));
            if (temporary) message.append(text(" for ", GRAY)).append(text(length, PEACH));
            else if (!p.ipBan()) message.append(text(" permanently", GRAY));
        }
        if (p.banUuids().size() > 1) {
            message.append(text(" (" + p.banUuids().size() + " accounts)", GRAY));
        }
        message.append(text(".", GRAY));
        String reason = removed ? p.removalReason() : p.reason();
        if (reason != null && !reason.isBlank()) message.append(text(" " + reason, PEACH));
        if (removed) return message.build();

        var card = Component.text().append(heading((temporary ? "Temp " : "") + action.name() + " "))
                .append(punishmentId(p.id()));
        if (p.type().equals("kick")) card.append(text("\n" + p.reason(), PEACH));
        if (hasDuration) card.append(detail("Duration", length));
        card.append(detail("Server", server));
        return message.hoverEvent(card.build()).build();
    }
}
