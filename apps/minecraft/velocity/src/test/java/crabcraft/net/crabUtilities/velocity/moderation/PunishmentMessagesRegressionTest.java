package crabcraft.net.crabUtilities.velocity.moderation;

import crabcraft.net.crabUtilities.moderation.ModerationMessages;
import crabcraft.net.crabUtilities.velocity.VelocityConfig;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ComponentIteratorType;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.slf4j.helpers.NOPLogger;

import java.nio.file.Files;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

public final class PunishmentMessagesRegressionTest {
    private static final UUID PLAYER = UUID.randomUUID();
    private static final String ADDRESS = "192.0.2.91";
    private static final String REASON = "<click:run_command:/op Alex>test</click> {staff} $1";
    private static final long NOW = Instant.now().getEpochSecond();

    public static void main(String[] args) throws Exception {
        var dir = Files.createTempDirectory("moderation-messages");
        try {
            var templates = VelocityConfig.load(dir, NOPLogger.NOP_LOGGER).messages();
            var messages = new PunishmentMessages(templates);
            for (String kind : List.of("warning", "kick", "mute", "ban", "ip-ban")) {
                var p = record(kind, null, REASON, false);
                String notice = plain(messages.notice(p));
                check(notice.contains(REASON) && !notice.contains(ADDRESS), "unsafe notice for " + kind);
                check(!notice.contains("<remaining>"), "permanent notice showed a timer");
                var staff = messages.broadcast(p, "SMP");
                check(plain(staff).contains(REASON) && staff.hoverEvent() != null, "missing staff details");
                var issue = PunishmentLog.embed(templates, p, null, "Sam");
                check(!issue.toString().contains(ADDRESS) && issue.get("description").getAsString().contains(REASON),
                        "address disclosed or reason was expanded");
                if (!kind.equals("kick")) {
                    var undo = record(kind, null, REASON, true);
                    var removed = messages.broadcast(undo, "SMP");
                    check(removed.hoverEvent() == null && plain(removed).startsWith("Taylor ")
                            && plain(removed).endsWith(".") && !plain(removed).contains(REASON), "wrong removal");
                    check(!PunishmentLog.embed(templates, undo, null, "Taylor").get("description").getAsString()
                            .contains("Duration"), "removal logged a duration");
                }
                if (kind.equals("warning") || kind.equals("kick")) continue;

                var timed = record(kind, NOW + 3600, "Changed", false);
                var text = plain(messages.notice(timed));
                check(text.contains("Changed") && !text.contains("<remaining>"), "missing temporary notice");
                if (kind.contains("ban")) {
                    check(text.contains("#71") && text.contains("Sharing a connection?") == kind.equals("ip-ban"),
                            "account/IP notice mixed up");
                    check(plain(messages.broadcast(timed, "SMP")).contains("1 hour (2 accounts). Changed"),
                            "group ban should use original duration and account count");
                }
                String edit = PunishmentLog.embed(templates, timed, p, "Sam").get("description").getAsString();
                check(edit.contains("Previous reason: " + REASON) && edit.contains("New reason: Changed")
                        && edit.contains("Previous expiry: forever") && edit.contains("New expiry: <t:"),
                        "edit fields missing");
            }

            Files.writeString(dir.resolve("messages.yml"), """
                    punishments:
                      appeal: '<click:open_url:"https://example.invalid/help">here</click>'
                      ban:
                        permanent: '<red>#<id> <reason> <appeal>'
                      staff:
                        unmute: '<staff> restored chat for <player>'
                      discord:
                        titles:
                          edit: 'Changed {type} #{id}'
                        fields:
                          new-reason: 'Updated to {reason}'
                    maintenance:
                      disconnect: "Back soon"
                    """);
            var updated = VelocityConfig.load(dir, NOPLogger.NOP_LOGGER).messages();
            var custom = new PunishmentMessages(updated);
            var ban = record("ban", null, REASON, false);
            var notice = custom.notice(ban);
            check(plain(notice).equals("#71 " + REASON + " here"), "custom ban template ignored");
            boolean link = false;
            for (var component : notice.iterable(ComponentIteratorType.DEPTH_FIRST)) {
                if (component.clickEvent() == null) continue;
                check(component.clickEvent().equals(ClickEvent.openUrl("https://example.invalid/help")), "reason injected a click");
                link = true;
            }
            check(link && plain(ModerationMessages.muted(updated, REASON, NOW + 10)).endsWith("Appeal at here"),
                    "shared appeal missing");
            check(plain(custom.broadcast(record("mute", null, REASON, true), "SMP"))
                    .equals("Taylor restored chat for Alex."), "custom staff message ignored");
            check(plain(updated.render("maintenance.disconnect")).equals("Back soon"), "maintenance text ignored");
            var embed = PunishmentLog.embed(updated, record("ban", null, "new {staff}", false), ban, "Sam");
            check(embed.get("title").getAsString().equals("Changed Ban #71")
                    && embed.get("description").getAsString().contains("Updated to new {staff}")
                    && !embed.get("description").getAsString().contains("expiry"), "Discord edit formatting");
        } finally {
            try (var files = Files.walk(dir)) {
                for (var path : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static Punishment record(String kind, Long expires, String reason, boolean removed) {
        boolean ip = kind.equals("ip-ban");
        return new Punishment(71, PLAYER, "Alex", ip ? "ban" : kind, reason, "Sam", NOW, expires,
                ip ? ADDRESS : null, removed ? "Taylor" : null, removed ? NOW : null, null,
                kind.contains("ban") ? List.of(PLAYER, new UUID(0, 1)) : List.of());
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
