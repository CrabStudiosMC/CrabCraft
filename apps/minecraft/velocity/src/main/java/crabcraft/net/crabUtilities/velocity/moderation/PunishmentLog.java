package crabcraft.net.crabUtilities.velocity.moderation;

import com.google.gson.JsonObject;
import crabcraft.net.crabUtilities.config.MessageTemplates;
import crabcraft.net.crabUtilities.moderation.ModerationMessages;
import crabcraft.net.crabUtilities.velocity.DiscordWebhook;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

public final class PunishmentLog {
    private static final String PREFIX = "punishments.discord.";

    private PunishmentLog() {}

    static void send(DiscordWebhook webhook, MessageTemplates messages, Punishment current,
                     Punishment previous, String actor) {
        webhook.sendEmbed(embed(messages, current, previous, actor));
    }

    static JsonObject embed(MessageTemplates messages, Punishment current, Punishment previous, String actor) {
        boolean removed = current.removedAt() != null;
        String action = previous == null ? PunishmentMessages.action(current) : "edit";
        String forever = messages.get(PREFIX + "permanent");
        String missing = messages.get(PREFIX + "missing-reason");

        // Only expose display fields. IP addresses and the linked UUIDs stay on the proxy.
        Map<String, String> values = new HashMap<>();
        values.put("id", Integer.toString(current.id()));
        values.put("player", current.player());
        values.put("staff", actor);
        values.put("type", messages.get("punishments.types." + PunishmentMessages.kind(current)));
        values.put("count", Integer.toString(current.banUuids().size()));
        values.put("reason", reason(removed ? current.removalReason() : current.reason(), missing));

        var fields = new ArrayList<String>();
        fields.add("staff");
        if (previous != null) {
            if (!previous.reason().equals(current.reason())) {
                values.put("previous_reason", reason(previous.reason(), missing));
                fields.add("previous-reason");
                fields.add("new-reason");
            }
            if (!Objects.equals(previous.expiresAt(), current.expiresAt())) {
                values.put("previous_expiry", expiry(previous.expiresAt(), forever));
                values.put("expiry", expiry(current.expiresAt(), forever));
                fields.add("previous-expiry");
                fields.add("new-expiry");
            }
        } else {
            if (!removed && !current.type().equals("kick")) {
                values.put("duration", current.expiresAt() == null ? forever
                        : ModerationMessages.duration(current.expiresAt() - current.createdAt()));
                fields.add("duration");
            }
            fields.add("reason");
        }
        if (current.banUuids().size() > 1) fields.add("accounts");

        String title = limit(DiscordWebhook.format(messages.get(PREFIX + "titles." + action), values), 256);
        String footer = limit(DiscordWebhook.format(messages.get(PREFIX + "footer"), values), 2048);
        var lines = new ArrayList<String>();
        lines.add(DiscordWebhook.format(messages.get(PREFIX + "summary." + action), values));
        for (String field : fields) {
            String line = DiscordWebhook.format(messages.get(PREFIX + "fields." + field), values);
            if (!line.isBlank()) lines.add(line);
        }
        int colour = removed ? 0x22C55E : switch (current.type()) {
            case "ban" -> 0xF97316;
            case "warning" -> 0xFDBA74;
            default -> 0xF59E0B;
        };
        var embed = new JsonObject();
        embed.addProperty("title", title);
        embed.addProperty("description", limit(String.join("\n", lines), Math.min(4096, 6000 - title.length() - footer.length())));
        embed.addProperty("color", colour);
        if (!footer.isBlank()) {
            var label = new JsonObject();
            label.addProperty("text", footer);
            embed.add("footer", label);
        }
        return embed;
    }

    private static String expiry(Long seconds, String forever) {
        return seconds == null ? forever : "<t:" + seconds + ":F>";
    }

    private static String reason(String value, String missing) {
        return value == null || value.isBlank() ? missing : limit(value, 1800);
    }

    private static String limit(String value, int max) {
        if (value.length() <= max) return value;
        int end = max - 1;
        if (Character.isHighSurrogate(value.charAt(end - 1))) end--;
        return value.substring(0, end) + "…";
    }
}
