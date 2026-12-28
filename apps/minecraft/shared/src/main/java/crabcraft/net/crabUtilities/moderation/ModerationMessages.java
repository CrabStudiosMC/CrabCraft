package crabcraft.net.crabUtilities.moderation;

import crabcraft.net.crabUtilities.config.MessageTemplates;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

import java.time.Instant;
import java.util.StringJoiner;

public final class ModerationMessages {
    private static final TextColor PEACH = TextColor.color(0xFDBA74);

    private ModerationMessages() {}

    public static Component name(String value) {
        return Component.text(value, PEACH);
    }

    public static TagResolver appeal(MessageTemplates messages) {
        return Placeholder.component("appeal", messages.render("punishments.appeal"));
    }

    public static TagResolver remaining(Long expiresAt) {
        if (expiresAt == null) return TagResolver.empty();
        return Placeholder.unparsed("remaining", duration(expiresAt - Instant.now().getEpochSecond()));
    }

    public static Component muted(MessageTemplates messages, String reason, Long expiresAt) {
        String key = expiresAt == null ? "punishments.mute-reminder.permanent" : "punishments.mute-reminder.temporary";
        return messages.render(key, Placeholder.unparsed("reason", reason), remaining(expiresAt), appeal(messages));
    }

    public static String duration(long seconds) {
        if (seconds <= 0) return "expired";
        StringJoiner result = new StringJoiner(", ");
        long days = seconds / 86_400;
        addUnit(result, days / 365, "year");
        days %= 365;
        addUnit(result, days / 30, "month");
        days %= 30;
        addUnit(result, days / 7, "week");
        addUnit(result, days % 7, "day");
        addUnit(result, seconds / 3600 % 24, "hour");
        addUnit(result, seconds / 60 % 60, "minute");
        addUnit(result, seconds % 60, "second");
        return result.toString();
    }

    private static void addUnit(StringJoiner result, long amount, String unit) {
        if (amount > 0) result.add(amount + " " + unit + (amount == 1 ? "" : "s"));
    }
}
