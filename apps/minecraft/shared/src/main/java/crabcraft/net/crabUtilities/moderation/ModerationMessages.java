package crabcraft.net.crabUtilities.moderation;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.TextColor;

import java.time.Instant;
import java.util.StringJoiner;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.GOLD;
import static net.kyori.adventure.text.format.NamedTextColor.GRAY;

public final class ModerationMessages {
    public static final TextColor ORANGE = TextColor.color(0xF97316);
    public static final TextColor PEACH = TextColor.color(0xFDBA74);

    private ModerationMessages() {}

    public static Component name(String value) {
        return text(value, PEACH);
    }

    public static Component punishmentId(int id) {
        return text("#" + id, GOLD);
    }

    public static Component detail(String label, String value) {
        return text("\n" + label + " ", GRAY).append(text(value, PEACH));
    }

    public static Component heading(String title) {
        String letters = "ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘqʀsᴛᴜᴠᴡxʏᴢ";
        var result = new StringBuilder(title.length());
        for (int i = 0; i < title.length(); i++) {
            char ch = Character.toLowerCase(title.charAt(i));
            result.append(ch >= 'a' && ch <= 'z' ? letters.charAt(ch - 'a') : ch);
        }
        return text(result.toString(), ORANGE);
    }

    public static Component muteRestriction(Long expiresAt, boolean reminder) {
        String message = expiresAt == null ? "You can't use text or voice chat."
                : "You can use text and voice chat again in ";
        Component line = reminder ? heading(message) : text(message, GRAY);
        if (expiresAt == null) return line;
        return line.append(text(duration(expiresAt - Instant.now().getEpochSecond()), PEACH))
                .append(text(".", reminder ? ORANGE : GRAY));
    }

    public static Component muted(String reason, Long expiresAt) {
        return muteRestriction(expiresAt, true).append(text("\n" + reason, PEACH))
                .append(text("\nAppeal at discord.crabcraft.net", GRAY)
                        .clickEvent(ClickEvent.openUrl("https://discord.crabcraft.net")));
    }

    public static Component maintenance() {
        return Component.text()
                .append(heading("CrabCraft is down for maintenance"))
                .append(text("\nPlease try again in a little while.", GRAY))
                .build();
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
