package crabcraft.net.crabUtilities.velocity.moderation;

import com.google.gson.JsonObject;
import crabcraft.net.crabUtilities.moderation.ModerationMessages;
import crabcraft.net.crabUtilities.velocity.DiscordWebhook;

import java.util.Objects;

public final class PunishmentLog {
    private record Action(String title, String verb, int colour) {}

    private PunishmentLog() {}

    public static void send(DiscordWebhook webhook, Punishment current, Punishment previous, String actor) {
        boolean removed = current.removedAt() != null;
        String ban = current.ipBan() ? "IP Ban" : "Ban";
        Action action = switch (current.type()) {
            case "ban" -> removed
                    ? new Action(ban + " Removed", "unbanned", 0x22C55E)
                    : new Action(ban + " Issued", current.ipBan() ? "IP-banned" : "banned", 0xF97316);
            case "mute" -> removed
                    ? new Action("Unmuted", "unmuted", 0x22C55E)
                    : new Action("Muted", "muted", 0xF59E0B);
            case "warning" -> removed
                    ? new Action("Warning Removed", "unwarned", 0x22C55E)
                    : new Action("Warned", "warned", 0xFDBA74);
            default -> new Action("Kicked", "kicked", 0xF59E0B);
        };

        String title = action.title();
        String description;
        if (previous != null) {
            title = switch (current.type()) {
                case "ban" -> ban;
                case "mute" -> "Mute";
                case "warning" -> "Warning";
                default -> "Kick";
            } + " Edited";
            description = current.player() + "\n• By: " + actor;
            if (!previous.reason().equals(current.reason())) {
                description += "\n• Previous reason: " + reason(previous.reason())
                        + "\n• New reason: " + reason(current.reason());
            }
            if (!Objects.equals(previous.expiresAt(), current.expiresAt())) {
                description += "\n• Previous expiry: " + expiry(previous.expiresAt())
                        + "\n• New expiry: " + expiry(current.expiresAt());
            }
        } else {
            description = current.player() + " " + action.verb() + "\n• By: " + actor;
            if (!removed && !current.type().equals("kick")) {
                description += "\n• Duration: " + (current.expiresAt() == null ? "forever"
                        : ModerationMessages.duration(current.expiresAt() - current.createdAt()));
            }
            description += "\n• Reason: " + reason(removed ? current.removalReason() : current.reason());
        }

        if (current.banUuids().size() > 1) description += "\n• Accounts: " + current.banUuids().size();
        JsonObject embed = new JsonObject();
        embed.addProperty("title", title);
        embed.addProperty("description", description);
        embed.addProperty("color", action.colour());
        JsonObject footer = new JsonObject();
        footer.addProperty("text", "#" + current.id());
        embed.add("footer", footer);
        webhook.sendEmbed(embed);
    }

    private static String expiry(Long seconds) {
        return seconds == null ? "forever" : "<t:" + seconds + ":F>";
    }

    private static String reason(String value) {
        if (value == null || value.isBlank()) return "Undefined";
        // An edit includes both reasons inside Discord's 4,096-character description limit.
        return value.length() > 1_800 ? value.substring(0, 1_799) + "…" : value;
    }
}
