package crabcraft.net.crabUtilities.velocity;

import org.slf4j.helpers.NOPLogger;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

public final class VelocityConfigRegressionTest {
    private static final List<String> FILES = List.of("config.yml", "messages.yml",
            "modules/chat.yml", "modules/moderation.yml", "modules/voicechat.yml");

    public static void main(String[] args) throws Exception {
        var directory = Files.createTempDirectory("proxy-config");
        try {
            var defaults = VelocityConfig.load(directory, NOPLogger.NOP_LOGGER);
            for (String path : FILES) {
                try (var resource = VelocityConfig.class.getResourceAsStream("/" + path)) {
                    check(resource != null && Arrays.equals(resource.readAllBytes(), Files.readAllBytes(directory.resolve(path))),
                            "fresh installation changed " + path);
                }
            }
            check(defaults.getPunishmentWebhookUrl().isEmpty() && defaults.getMetricsPort() == 0
                    && defaults.getMetricsBind().equals("127.0.0.1"), "public services must be opt-in");
            check(defaults.getSilentJoinHosts().equals(List.of("mods.crabcraft.net")), "missing silent host");
            check(!Files.readString(directory.resolve("config.yml")).contains("staff-chat:"), "chat left in core");

            Files.writeString(directory.resolve("config.yml"), """
                    redis:
                      port: 6398
                    metrics:
                      port: 9191
                    """);
            Files.writeString(directory.resolve("modules/chat.yml"), """
                    private-messages:
                      incoming-sound:
                        volume: 0.35
                    join-leave-messages:
                      silent-join-hosts: []
                      ignored-servers: [Lobby]
                      discord:
                        webhook-url: "public"
                    public-chat:
                      allowed-origins: ["https://test.invalid"]
                      replay-messages: 100
                    """);
            Files.writeString(directory.resolve("modules/voicechat.yml"), "voicechat: {cross-server: {enabled: false}}");
            Files.writeString(directory.resolve("modules/moderation.yml"), "punishments: {webhook-url: private}");
            String custom = """
                    # Keep this comment
                    staff-chat:
                      format: "<aqua><sender> <message>"
                    private-messages:
                      player-not-found: "Offline"
                    join-leave-messages:
                      discord:
                        swap: "{username} moved"
                    punishments:
                      kick: |-
                        Goodbye
                        <reason>
                    """;
            Path messages = directory.resolve("messages.yml");
            Files.writeString(messages, custom);
            var next = VelocityConfig.load(directory, NOPLogger.NOP_LOGGER);
            check(next.getRedisPort() == 6398 && next.getMetricsPort() == 9191,
                    "core defaults overrode user settings");
            check(!defaults.includesMetricsFor("Limbo") && !next.includesMetricsFor("LIMBO")
                    && next.includesMetricsFor("Limbo-SMP") && next.includesMetricsFor("Lobby"),
                    "fresh and upgraded configs should exclude only Limbo from metrics");
            check(next.getStaffChatFormat().equals("<aqua><sender> <message>")
                    && next.getMsgPlayerNotFound().equals("Offline")
                    && next.getDiscordSwapFormat().equals("{username} moved")
                    && next.getMsgIncomingFormat().equals(defaults.getMsgIncomingFormat()), "split messages lost");
            check(next.getSilentJoinHosts().isEmpty() && next.getIgnoredServers().equals(List.of("lobby")),
                    "custom server lists were overwritten");
            check(next.getPublicChatAllowedOrigins().equals(List.of("https://test.invalid"))
                    && next.getPublicChatReplayMessages() == 20, "public chat values or limits changed");
            check(next.getMsgIncomingSoundVolume() == 0.35f && !next.isVoicechatCrossServerEnabled(), "modules ignored");
            check(next.getPunishmentWebhookUrl().equals("private") && next.getDiscordWebhookUrl().equals("public")
                    && next.getStaffChatDiscordWebhookUrl().isEmpty(), "webhooks crossed channels");
            check(next.messages().get("punishments.kick").equals("Goodbye\n<reason>"), "multiline text lost");
            check(Files.readString(messages).equals(custom), "reload rewrote customised messages");
            check(defaults.getRedisPort() == 6379, "reloading mutated a published snapshot");

            for (String malformed : List.of("bad: [", "punishments: bad", "punishments: {warning: [wrong]}")) {
                Files.writeString(messages, malformed);
                try {
                    VelocityConfig.load(directory, NOPLogger.NOP_LOGGER);
                    throw new AssertionError("malformed messages.yml accepted: " + malformed);
                } catch (VelocityConfig.LoadException expected) {
                    check(expected.getMessage().contains("messages.yml"), "bad configuration did not identify its file");
                }
                check(Files.readString(messages).equals(malformed), "broken input was overwritten");
            }
            Files.delete(messages);
            var restored = VelocityConfig.load(directory, NOPLogger.NOP_LOGGER);
            check(restored.getStaffChatFormat().equals(defaults.getStaffChatFormat())
                    && restored.getRedisPort() == 6398, "replacing a missing file reset other files");

            Path core = directory.resolve("config.yml");
            Files.writeString(core, "metrics: {excluded-servers: [' Lobby ', Stage]}");
            var filtered = VelocityConfig.load(directory, NOPLogger.NOP_LOGGER);
            check(!filtered.includesMetricsFor("lobby") && !filtered.includesMetricsFor("STAGE")
                    && filtered.includesMetricsFor("Limbo"), "custom metrics exclusions must replace defaults");
            Files.writeString(core, "metrics: {excluded-servers: []}");
            check(VelocityConfig.load(directory, NOPLogger.NOP_LOGGER).includesMetricsFor("Limbo"),
                    "empty metrics exclusions must allow every backend");
        } finally {
            try (var files = Files.walk(directory)) {
                for (Path path : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
