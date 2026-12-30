package crabcraft.net.crabUtilities.config;

import crabcraft.net.crabUtilities.moderation.ModerationMessages;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

public final class ModuleConfigManagerRegressionTest {

    private ModuleConfigManagerRegressionTest() {
    }

    public static void main(String[] args) throws Exception {
        verifyBundledLayoutAndMergedView();
        verifyMetricsOptIn();
        verifyMessages();
        verifyDefaultMergePreservesCustomValues();
        verifyValueStagingDoesNotMutateCachedConfiguration();
        verifyPathOwnership();
        verifyCustomCommentsArePreserved();
    }

    private static void verifyMetricsOptIn() throws Exception {
        var defaults = load("config.yml");
        check("auto".equals(defaults.getString("backend-name")) && !defaults.getBoolean("metrics.enabled"),
                "fresh Paper should discover its name with metrics opt-in");
        for (String name : List.of("", "SMP")) {
            var config = new YamlConfiguration();
            config.set("metrics.server", name);
            ModuleConfigManager.mergeDefaults(config, defaults);
            check(config.getBoolean("metrics.enabled") == !name.isEmpty()
                    && name.equals(config.getString("metrics.server")), "lost existing metrics setting");
            config.set("metrics.enabled", false);
            ModuleConfigManager.mergeDefaults(config, defaults);
            check(!config.getBoolean("metrics.enabled"), "overrode an explicit opt-out");
        }
    }

    private static void verifyMessages() throws Exception {
        var defaults = load("messages.yml");
        var chat = load("modules/chat.yml");
        var tweaks = load("modules/tweaks.yml");
        for (String key : defaults.getKeys(true)) {
            if (!defaults.isConfigurationSection(key)) {
                check(!chat.contains(key) && !tweaks.contains(key), "duplicate message setting " + key);
            }
        }
        var custom = new YamlConfiguration();
        custom.set("global-chat.format", "Chat <message>");
        custom.set("punishments.mute-reminder.permanent", "Blocked: <reason>");
        custom.set("punishments.history.entry", "Entry #<id>");
        var messages = ModuleConfigManager.readMessages(custom, defaults);
        var plain = PlainTextComponentSerializer.plainText();
        check(plain.serialize(messages.render("punishments.history.entry", Placeholder.unparsed("id", "7")))
                .equals("Entry #7"), "history template ignored");
        check(plain.serialize(ModerationMessages.muted(messages, "<red>literal", null))
                .equals("Blocked: <red>literal"), "mute reason was parsed as markup");
        check(messages.get("punishments.buttons.confirm").equals("Confirm undo")
                && !custom.contains("punishments.buttons.confirm"), "missing defaults or mutation");
        custom.set("global-chat.format", "New chat <message>");
        check(ModuleConfigManager.readMessages(custom, defaults).get("global-chat.format").startsWith("New")
                && messages.get("global-chat.format").startsWith("Chat"), "message snapshot mutated");
        custom.set("punishments.history.entry", List.of("wrong"));
        try {
            ModuleConfigManager.readMessages(custom, defaults);
            throw new AssertionError("list accepted in place of text");
        } catch (InvalidConfigurationException expected) {
            check(expected.getMessage().contains("punishments.history.entry"), "invalid template not identified");
        }
    }

    private static void verifyValueStagingDoesNotMutateCachedConfiguration() {
        YamlConfiguration cached = new YamlConfiguration();
        cached.set("media.discs.volume", 1.0D);

        YamlConfiguration staged = ModuleConfigManager.copyWithValues(
                cached,
                Map.of("media.discs.volume", 0.35D));

        check(cached.getDouble("media.discs.volume") == 1.0D,
                "staging a module save mutated the cached configuration");
        check(staged.getDouble("media.discs.volume") == 0.35D,
                "staged module values were not applied to the copy");
    }

    private static void verifyBundledLayoutAndMergedView() throws Exception {
        YamlConfiguration core = load("config.yml");
        YamlConfiguration merged = load("config.yml");

        for (ModuleConfigManager.ModuleSpec module : ModuleConfigManager.MODULES) {
            YamlConfiguration config = load("modules/" + module.fileName());
            for (String section : module.sections()) {
                check(!core.contains(section, true),
                        section + " still appears in the core config");
                check(config.isConfigurationSection(section),
                        module.fileName() + " does not own " + section);
            }
            ModuleConfigManager.overlayModule(merged, module, config);
        }

        check(!merged.contains("metrics.server") && !merged.contains("voicechat.cross-server.this-backend")
                && !merged.contains("bingo.source-backend"), "fresh config duplicates the shared name");
        check(merged.getString("redis.host", "").equals("localhost"),
                "core configuration disappeared from the merged view");
        check(merged.getBoolean("mod-protocols.jade.enabled"),
                "integration configuration disappeared from the merged view");
        check(!merged.getBoolean("mod-protocols.accurate-block-placement.enabled"),
                "accurate block placement is not opt-in in the merged view");
        check(merged.getString("media.providers.ffmpeg-path", "").equals("auto"),
                "media configuration disappeared from the merged view");
        check(!merged.getBoolean("builder-stick.enabled", true),
                "builder stick must be off by default");
        check(merged.getDouble("builder-stick.archaeology-chance-percent") == 2.0,
                "archaeology must default to two percent");
        check(!merged.getBoolean("tweaks.view-distance.enabled"),
                "view-distance tweak is not opt-in in the merged view");
    }

    private static void verifyDefaultMergePreservesCustomValues() throws Exception {
        YamlConfiguration custom = new YamlConfiguration();
        custom.set("media.discs.volume", 0.35D);

        boolean changed = ModuleConfigManager.mergeDefaults(
                custom,
                load("modules/media.yml"));

        check(changed, "missing media defaults were not added");
        check(custom.getDouble("media.discs.volume") == 0.35D,
                "custom media value was overwritten by a default");
        check(custom.getString("media.providers.ffmpeg-path", "").equals("auto"),
                "missing media provider default was not added");
        check("http://127.0.0.1:2333".equals(custom.getString("media.providers.lavalink.url")),
                "missing Lavalink default");
        custom.set("media.providers.lavalink.url", "node");
        check(!ModuleConfigManager.mergeDefaults(custom, load("modules/media.yml"))
                        && "node".equals(custom.getString("media.providers.lavalink.url")),
                "operator URL was replaced");
    }

    private static void verifyCustomCommentsArePreserved() throws Exception {
        YamlConfiguration defaults = load("modules/media.yml");
        YamlConfiguration custom = load("modules/media.yml");
        String path = "media.providers.lavalink.url";
        custom.setInlineComments(path, List.of());
        custom.setComments("media.providers.ffmpeg-path", List.of(" Our local binary"));
        check(!ModuleConfigManager.mergeDefaults(custom, defaults), "reload rewrote existing settings");
        check(custom.getInlineComments(path).isEmpty(), "reload restored stripped comments");
        check(custom.getComments("media.providers.ffmpeg-path").equals(List.of(" Our local binary")),
                "operator comment overwritten");
        custom.set(path, null);
        check(ModuleConfigManager.mergeDefaults(custom, defaults), "missing key ignored");
        check(!custom.getInlineComments(path).isEmpty(), "missing key added without its guidance");
        check(!ModuleConfigManager.mergeDefaults(custom, defaults), "repeat load rewrote the file");
    }

    private static void verifyPathOwnership() {
        check(moduleName("bingo.source-backend").equals("events"),
                "Bingo path was routed to the wrong module");
        check(moduleName("media.providers.ffmpeg-path").equals("media"),
                "media path was routed to the wrong module");
        check(moduleName("mod-protocols.jade.enabled").equals("integrations"),
                "Jade path was routed to the wrong module");
        check(moduleName("bluemap.sign-markers.enabled").equals("integrations"),
                "BlueMap path was routed to the wrong module");
        check(moduleName("global-chat.enabled").equals("chat"),
                "global chat path was routed to the wrong module");
        check(moduleName("builder-stick.enabled").equals("gameplay"),
                "builder stick path was routed to the wrong module");
        check(moduleName("restricted-area.enabled").equals("gameplay"),
                "restricted area path was routed to the wrong module");
        check(moduleName("tweaks.view-distance.enabled").equals("tweaks"),
                "tweak path was routed to the wrong module");
        check(ModuleConfigManager.moduleForPath("redis.host") == null,
                "core Redis path was routed to a module");

        List<String> names = ModuleConfigManager.MODULES.stream()
                .map(ModuleConfigManager.ModuleSpec::name)
                .toList();
        check(names.equals(List.of(
                        "integrations",
                        "events",
                        "chat",
                        "voicechat",
                        "media",
                        "gameplay",
                        "tweaks")),
                "reload module names changed unexpectedly");
    }

    private static String moduleName(String path) {
        ModuleConfigManager.ModuleSpec module =
                ModuleConfigManager.moduleForPath(path);
        check(module != null, "module path is not owned: " + path);
        return module.name();
    }

    private static YamlConfiguration load(String resource) throws Exception {
        try (InputStream input = ModuleConfigManagerRegressionTest.class
                .getClassLoader()
                .getResourceAsStream(resource)) {
            check(input != null, "bundled configuration is missing: " + resource);
            YamlConfiguration config = new YamlConfiguration();
            config.loadFromString(new String(input.readAllBytes(), StandardCharsets.UTF_8));
            return config;
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
