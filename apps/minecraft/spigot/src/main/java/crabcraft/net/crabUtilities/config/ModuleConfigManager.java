package crabcraft.net.crabUtilities.config;

import crabcraft.net.crabUtilities.CrabUtilities;
import org.bukkit.configuration.Configuration;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public final class ModuleConfigManager {

    static final List<ModuleSpec> MODULES = List.of(
            new ModuleSpec(
                    "integrations",
                    "integrations.yml",
                    List.of("mod-protocols", "bluemap")),
            new ModuleSpec("events", "events.yml", List.of("bingo")),
            new ModuleSpec("chat", "chat.yml", List.of("global-chat")),
            new ModuleSpec("voicechat", "voicechat.yml", List.of("voicechat")),
            new ModuleSpec("media", "media.yml", List.of("media")),
            new ModuleSpec(
                    "gameplay",
                    "gameplay.yml",
                    List.of("phantoms", "restricted-area", "builder-stick")),
            new ModuleSpec("tweaks", "tweaks.yml", List.of("tweaks")));

    private static final String CORE = "core";
    private static final String MESSAGES = "messages";
    private static final String MODULE_DIRECTORY = "modules";

    private static final Map<String, ModuleSpec> BY_NAME = new LinkedHashMap<>();
    private static final Map<String, ModuleSpec> BY_SECTION = new LinkedHashMap<>();
    private static final List<String> RELOAD_TARGETS;

    static {
        for (ModuleSpec module : MODULES) {
            BY_NAME.put(module.name(), module);
            module.sections().forEach(section -> BY_SECTION.put(section, module));
        }
        List<String> targets = new ArrayList<>(List.of("all", CORE, MESSAGES));
        targets.addAll(BY_NAME.keySet());
        RELOAD_TARGETS = List.copyOf(targets);
    }

    private final CrabUtilities plugin;
    private final Path dataFolder;
    private volatile MessageTemplates messages;
    private final Map<ModuleSpec, YamlConfiguration> moduleConfigs = new LinkedHashMap<>();

    public ModuleConfigManager(CrabUtilities plugin) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.dataFolder = plugin.getDataFolder().toPath();
    }

    public void initialise() {
        reloadAll();
    }

    public void reload(String target) {
        String normalised = target.toLowerCase(Locale.ROOT);
        if (normalised.equals("all")) {
            reloadAll();
            return;
        }
        if (normalised.equals(CORE)) {
            reloadCore();
            return;
        }

        if (normalised.equals(MESSAGES)) {
            messages = loadMessages();
            return;
        }

        ModuleSpec module = BY_NAME.get(normalised);
        if (module == null) {
            throw new IllegalArgumentException("Unknown configuration module: " + target);
        }
        reloadModule(module);
    }

    public MessageTemplates messages() {
        return messages;
    }

    public List<String> reloadTargets() {
        return RELOAD_TARGETS;
    }

    public void saveValues(Map<String, ?> values) {
        if (values.isEmpty()) {
            return;
        }

        ModuleSpec targetModule = null;
        for (Map.Entry<String, ?> entry : values.entrySet()) {
            ModuleSpec module = moduleForPath(entry.getKey());
            if (module == null) {
                throw new IllegalArgumentException(
                        "Configuration path is not owned by a module: "
                                + entry.getKey());
            }
            if (targetModule != null && !targetModule.equals(module)) {
                throw new IllegalArgumentException(
                        "Configuration values must belong to one module");
            }
            targetModule = module;
        }

        YamlConfiguration current = moduleConfigs.get(targetModule);
        if (current == null) {
            throw new IllegalStateException("Module configuration has not been loaded");
        }
        YamlConfiguration staged = copyWithValues(current, values);

        try {
            saveAtomically(staged, modulePath(targetModule));
        } catch (IOException e) {
            throw new ModuleConfigException(configurationErrorMessage(e), e);
        }

        moduleConfigs.put(targetModule, staged);
        values.forEach((path, value) -> plugin.getConfig().set(path, value));
    }

    static YamlConfiguration copyWithValues(
            YamlConfiguration source,
            Map<String, ?> values) {
        YamlConfiguration copy = new YamlConfiguration();
        try {
            copy.loadFromString(source.saveToString());
        } catch (InvalidConfigurationException impossible) {
            throw new IllegalStateException(
                    "Could not copy valid module configuration",
                    impossible);
        }
        values.forEach(copy::set);
        return copy;
    }

    static boolean mergeDefaults(
            FileConfiguration target,
            Configuration defaults) {
        boolean changed = false;
        for (String key : defaults.getKeys(true)) {
            // An administrator may intentionally remove or replace bundled comments.
            if (target.contains(key, true)) continue;
            if (defaults.isConfigurationSection(key)) {
                target.createSection(key);
            } else {
                // Before metrics.enabled, a non-empty server name opted the backend in.
                if (key.equals("metrics.enabled") && target.contains("metrics.server", true)) {
                    target.set(key, !target.getString("metrics.server", "").isBlank());
                } else if (key.equals("stats-push.enabled") && target.contains("season", true)) {
                    // Preserve the old opt-in. Velocity now chooses the season.
                    target.set(key, !target.getString("season", "").isBlank());
                } else {
                    target.set(key, defaults.get(key));
                }
            }
            copyComments(defaults, target, key);
            changed = true;
        }
        return changed;
    }

    static void overlayModule(
            FileConfiguration target,
            ModuleSpec module,
            YamlConfiguration config) {
        for (String section : module.sections()) {
            target.set(section, config.get(section));
            copyComments(config, target, section);
        }
    }

    /** Use the same defaults when running without a live server configuration. */
    public static MessageTemplates bundledMessages() {
        return Bundled.MESSAGES;
    }

    private static final class Bundled {
        private static final MessageTemplates MESSAGES = loadBundledMessages();
    }

    private static MessageTemplates loadBundledMessages() {
        try {
            return readMessages(new YamlConfiguration(), loadResource("messages.yml"));
        } catch (IOException | InvalidConfigurationException e) {
            throw new ModuleConfigException(configurationErrorMessage(e), e);
        }
    }

    private MessageTemplates loadMessages() {
        String resource = "messages.yml";
        Path path = dataFolder.resolve(resource);
        if (Files.notExists(path)) plugin.saveResource(resource, false);
        try {
            return readMessages(load(path), loadResource(resource));
        } catch (IOException | InvalidConfigurationException e) {
            throw new ModuleConfigException(configurationErrorMessage(e), e);
        }
    }

    // Message keys can share section names with feature switches. Keep them separate.
    static MessageTemplates readMessages(Configuration custom, Configuration defaults)
            throws InvalidConfigurationException {
        Map<String, String> values = new LinkedHashMap<>();
        for (String key : defaults.getKeys(true)) {
            if (defaults.isConfigurationSection(key)) {
                if (custom.contains(key) && !custom.isConfigurationSection(key)) {
                    throw new InvalidConfigurationException("Expected a section in messages.yml at " + key);
                }
                continue;
            }
            if (!(custom.get(key, defaults.get(key)) instanceof String text)) {
                throw new InvalidConfigurationException("Expected text in messages.yml at " + key);
            }
            values.put(key, text);
        }
        return new MessageTemplates(values);
    }

    private void reloadAll() {
        try {
            ensureModuleFiles();
            MessageTemplates nextMessages = loadMessages();

            PreparedConfiguration core = prepare(
                    dataFolder.resolve("config.yml"),
                    "config.yml");
            Map<ModuleSpec, PreparedConfiguration> preparedModules =
                    new LinkedHashMap<>();
            for (ModuleSpec module : MODULES) {
                preparedModules.put(
                        module,
                        prepare(
                                modulePath(module),
                                resourcePath(module)));
            }

            saveIfChanged(core);
            for (PreparedConfiguration prepared : preparedModules.values()) {
                saveIfChanged(prepared);
            }

            plugin.reloadConfig();
            messages = nextMessages;
            moduleConfigs.clear();
            for (Map.Entry<ModuleSpec, PreparedConfiguration> entry
                    : preparedModules.entrySet()) {
                YamlConfiguration config = entry.getValue().config();
                moduleConfigs.put(entry.getKey(), config);
                overlayModule(plugin.getConfig(), entry.getKey(), config);
            }
            warnAboutIgnoredLegacySections(core.config());
        } catch (IOException | InvalidConfigurationException e) {
            throw new ModuleConfigException(configurationErrorMessage(e), e);
        }
    }

    private void reloadCore() {
        try {
            PreparedConfiguration core = prepare(
                    dataFolder.resolve("config.yml"),
                    "config.yml");
            saveIfChanged(core);
            plugin.reloadConfig();
            moduleConfigs.forEach(
                    (module, config) -> overlayModule(plugin.getConfig(), module, config));
            warnAboutIgnoredLegacySections(core.config());
        } catch (IOException | InvalidConfigurationException e) {
            throw new ModuleConfigException(configurationErrorMessage(e), e);
        }
    }

    private void reloadModule(ModuleSpec module) {
        try {
            ensureModuleFile(module);
            PreparedConfiguration prepared = prepare(
                    modulePath(module),
                    resourcePath(module));
            saveIfChanged(prepared);
            moduleConfigs.put(module, prepared.config());
            overlayModule(plugin.getConfig(), module, prepared.config());
        } catch (IOException | InvalidConfigurationException e) {
            throw new ModuleConfigException(configurationErrorMessage(e), e);
        }
    }

    private PreparedConfiguration prepare(
            Path path,
            String defaultResource)
            throws IOException, InvalidConfigurationException {
        YamlConfiguration config = load(path);
        YamlConfiguration defaults = loadResource(defaultResource);
        return new PreparedConfiguration(path, config, mergeDefaults(config, defaults));
    }

    private void ensureModuleFiles() throws IOException {
        Files.createDirectories(dataFolder.resolve(MODULE_DIRECTORY));
        for (ModuleSpec module : MODULES) {
            ensureModuleFile(module);
        }
    }

    private void ensureModuleFile(ModuleSpec module) {
        Path path = modulePath(module);
        if (!Files.exists(path)) {
            plugin.saveResource(resourcePath(module), false);
        }
    }

    private YamlConfiguration load(Path path)
            throws IOException, InvalidConfigurationException {
        YamlConfiguration config = new YamlConfiguration();
        try {
            config.load(path.toFile());
        } catch (IOException | InvalidConfigurationException e) {
            throw new ModuleConfigException(
                    "Invalid configuration in "
                            + dataFolder.relativize(path)
                            + ": "
                            + e.getMessage(),
                    e);
        }
        return config;
    }

    private static YamlConfiguration loadResource(String resource)
            throws IOException, InvalidConfigurationException {
        YamlConfiguration config = new YamlConfiguration();
        try (var input = ModuleConfigManager.class.getResourceAsStream("/" + resource)) {
            if (input == null) {
                throw new IOException("Bundled configuration is missing: " + resource);
            }
            config.load(new InputStreamReader(input, StandardCharsets.UTF_8));
        }
        return config;
    }

    private void saveIfChanged(PreparedConfiguration prepared)
            throws IOException {
        if (prepared.changed()) {
            saveAtomically(prepared.config(), prepared.path());
        }
    }

    private void warnAboutIgnoredLegacySections(Configuration core) {
        List<String> ignored = BY_SECTION.keySet().stream()
                .filter(section -> core.contains(section, true))
                .toList();
        if (!ignored.isEmpty()) {
            plugin.getLogger().warning(
                    "Module sections in config.yml are ignored: "
                            + String.join(", ", ignored)
                            + ". Move customised values into the matching modules/*.yml files.");
        }
    }

    static ModuleSpec moduleForPath(String path) {
        int separator = path.indexOf('.');
        String section = separator < 0 ? path : path.substring(0, separator);
        return BY_SECTION.get(section);
    }

    private Path modulePath(ModuleSpec module) {
        return dataFolder.resolve(MODULE_DIRECTORY).resolve(module.fileName());
    }

    private String resourcePath(ModuleSpec module) {
        return MODULE_DIRECTORY + "/" + module.fileName();
    }

    private static void copyComments(
            Configuration source,
            FileConfiguration target,
            String path) {
        if (!source.getComments(path).isEmpty()) {
            target.setComments(path, source.getComments(path));
        }
        if (!source.getInlineComments(path).isEmpty()) {
            target.setInlineComments(path, source.getInlineComments(path));
        }
    }

    private static void saveAtomically(
            YamlConfiguration config,
            Path destination) throws IOException {
        Files.createDirectories(destination.getParent());
        Path temporary = Files.createTempFile(
                destination.getParent(),
                "." + destination.getFileName(),
                ".tmp");
        try {
            Files.writeString(
                    temporary,
                    config.saveToString(),
                    StandardCharsets.UTF_8);
            try {
                Files.move(
                        temporary,
                        destination,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(
                        temporary,
                        destination,
                        StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static String configurationErrorMessage(Exception error) {
        return "Could not load CrabUtilities configuration: " + error.getMessage();
    }

    record ModuleSpec(String name, String fileName, List<String> sections) {
    }

    private record PreparedConfiguration(
            Path path,
            YamlConfiguration config,
            boolean changed) {
    }
}
