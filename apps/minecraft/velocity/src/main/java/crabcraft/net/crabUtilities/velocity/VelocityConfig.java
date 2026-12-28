package crabcraft.net.crabUtilities.velocity;

import crabcraft.net.crabUtilities.config.MessageTemplates;
import crabcraft.net.crabUtilities.velocity.db.LoginStreakService;
import org.slf4j.Logger;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.UnaryOperator;

/** All files are read before publishing a new configuration to the proxy. */
public final class VelocityConfig {
    private final MessageTemplates messages;
    private final String redisHost;
    private final int redisPort;
    private final String redisPassword;
    private final String redisChannel;
    private final String punishmentWebhookUrl;
    private final String staffChatDiscordWebhookUrl;
    private final String staffChatDiscordAvatarUrl;
    private final boolean msgIncomingSoundEnabled;
    private final String msgIncomingSoundKey;
    private final float msgIncomingSoundVolume;
    private final float msgIncomingSoundPitch;
    private final int apiPort;
    private final String metricsBind;
    private final int metricsPort;
    private final boolean publicChatEnabled;
    private final String publicChatStream;
    private final int publicChatReplayMessages;
    private final int publicChatMaxConnections;
    private final int publicChatMaxConnectionsPerIp;
    private final List<String> publicChatAllowedOrigins;
    private final List<String> ignoredServers;
    private final List<String> silentJoinHosts;
    private final String discordWebhookUrl;
    private final String dbUrl;
    private final String dbUsername;
    private final String dbPassword;
    private final boolean updateEnabled;
    private final long updateCheckIntervalHours;
    private final boolean updateIncludePrereleases;
    private final String updateGithubRepo;
    private final String updateGithubToken;
    private final boolean voicechatCrossServerEnabled;
    private final long voicechatPlayerHomeTtlSeconds;
    private final int loginStreakResetHourUtc;
    private final int loginStreakRequiredPlaySeconds;

    public static VelocityConfig load(Path dataDirectory, Logger logger) {
        ConfigurationNode core = read(dataDirectory, "config.yml");
        ConfigurationNode chat = read(dataDirectory, "modules/chat.yml");
        ConfigurationNode moderation = read(dataDirectory, "modules/moderation.yml");
        ConfigurationNode voice = read(dataDirectory, "modules/voicechat.yml");
        Map<String, String> templates = new LinkedHashMap<>();
        collectMessages(read(dataDirectory, "messages.yml"), "", templates);
        VelocityConfig config = new VelocityConfig(core, chat, moderation, voice, new MessageTemplates(templates));
        logger.debug("Loaded CrabUtilities configuration from {}", dataDirectory);
        return config;
    }

    // Copy resources verbatim on first start. Configurate drops comments when saving YAML.
    private static ConfigurationNode read(Path directory, String file) {
        Path path = directory.resolve(file);
        try (var in = VelocityConfig.class.getResourceAsStream("/" + file)) {
            if (in == null) throw new IOException("Missing bundled resource " + file);
            Files.createDirectories(path.getParent());
            if (Files.notExists(path)) {
                Files.copy(in, path);
                return YamlConfigurationLoader.builder().path(path).build().load();
            }
            var root = YamlConfigurationLoader.builder().path(path).build().load();
            if (root.raw() != null && !root.isMap()) throw new IOException("Expected a YAML mapping");
            var defaults = YamlConfigurationLoader.builder()
                    .source(() -> new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)))
                    .build().load();
            fillMissing(root, defaults, file);
            return root;
        } catch (IOException e) {
            throw new LoadException("Could not read " + file + ". Check the YAML and file permissions.", e);
        }
    }

    // Configurate's mergeFrom also repopulates cleared lists. Only restore absent keys.
    private static void fillMissing(ConfigurationNode root, ConfigurationNode defaults, String file) {
        defaults.childrenMap().forEach((key, fallback) -> {
            ConfigurationNode current = root.node(key);
            if (current.virtual()) {
                current.from(fallback);
            } else if (current.isMap() != fallback.isMap() || current.isList() != fallback.isList()) {
                throw new LoadException("Invalid structure in " + file + " at " + current.path(), null);
            } else if (fallback.isMap()) {
                fillMissing(current, fallback, file);
            }
        });
    }

    private static void collectMessages(ConfigurationNode section, String prefix, Map<String, String> target) {
        section.childrenMap().forEach((key, node) -> {
            String path = prefix + key;
            if (node.isMap()) {
                collectMessages(node, path + ".", target);
            } else if (node.raw() instanceof String text) {
                target.put(path, text);
            } else {
                throw new LoadException("Expected text in messages.yml at " + path, null);
            }
        });
    }

    static final class LoadException extends IllegalStateException {
        LoadException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private VelocityConfig(ConfigurationNode core, ConfigurationNode chat, ConfigurationNode moderation,
                           ConfigurationNode voice, MessageTemplates messages) {
        this.messages = messages;
        ConfigurationNode redis = core.node("redis");
        redisHost = redis.node("host").getString("localhost");
        redisPort = redis.node("port").getInt(6379);
        redisPassword = redis.node("password").getString("");
        redisChannel = redis.node("channel").getString("crabutilities:staffchat");
        punishmentWebhookUrl = moderation.node("punishments", "webhook-url").getString("");

        ConfigurationNode staffChatDiscord = chat.node("staff-chat", "discord");
        staffChatDiscordWebhookUrl = staffChatDiscord.node("webhook-url").getString("");
        staffChatDiscordAvatarUrl = staffChatDiscord.node("avatar-url").getString("");

        ConfigurationNode sound = chat.node("private-messages", "incoming-sound");
        msgIncomingSoundEnabled = sound.node("enabled").getBoolean(true);
        msgIncomingSoundKey = sound.node("sound").getString("minecraft:entity.experience_orb.pickup");
        msgIncomingSoundVolume = sound.node("volume").getFloat(1.0f);
        msgIncomingSoundPitch = sound.node("pitch").getFloat(1.0f);

        apiPort = core.node("api", "port").getInt(8080);
        metricsBind = core.node("metrics", "bind").getString("127.0.0.1");
        metricsPort = core.node("metrics", "port").getInt(0);

        ConfigurationNode publicChat = chat.node("public-chat");
        publicChatEnabled = publicChat.node("enabled").getBoolean(false);
        String stream = publicChat.node("stream").getString("");
        publicChatStream = stream.isBlank() ? "crabcraft:public-chat" : stream;
        publicChatReplayMessages = Math.clamp(publicChat.node("replay-messages").getInt(6), 1, 20);
        publicChatMaxConnections = Math.max(1, publicChat.node("max-connections").getInt(64));
        publicChatMaxConnectionsPerIp = Math.max(1, publicChat.node("max-connections-per-ip").getInt(2));
        publicChatAllowedOrigins = strings(publicChat.node("allowed-origins"), UnaryOperator.identity());

        ConfigurationNode joinLeave = chat.node("join-leave-messages");
        ignoredServers = strings(joinLeave.node("ignored-servers"), name -> name.toLowerCase(Locale.ROOT));
        silentJoinHosts = strings(joinLeave.node("silent-join-hosts"), VelocityConfig::normaliseSilentJoinHost);
        discordWebhookUrl = joinLeave.node("discord", "webhook-url").getString("");

        ConfigurationNode database = core.node("database");
        dbUrl = database.node("url").getString("jdbc:postgresql://localhost:5432/crabcraft");
        dbUsername = database.node("username").getString("crabcraft");
        dbPassword = database.node("password").getString("");
        ConfigurationNode update = core.node("auto-update");
        updateEnabled = update.node("enabled").getBoolean(true);
        updateCheckIntervalHours = update.node("check-interval-hours").getLong(6L);
        updateIncludePrereleases = update.node("include-prereleases").getBoolean(false);
        updateGithubRepo = update.node("github-repo").getString("CrabCraftMC/CrabCraft");
        updateGithubToken = update.node("github-token").getString("");

        ConfigurationNode crossServer = voice.node("voicechat", "cross-server");
        voicechatCrossServerEnabled = crossServer.node("enabled").getBoolean(true);
        voicechatPlayerHomeTtlSeconds = crossServer.node("player-home-ttl-seconds").getLong(300L);

        ConfigurationNode streaks = core.node("login-streaks");
        loginStreakResetHourUtc = streaks.node("reset-hour-utc").getInt(LoginStreakService.DEFAULT_RESET_HOUR_UTC);
        loginStreakRequiredPlaySeconds = LoginStreakService.minutesToSeconds(
                streaks.node("required-play-minutes").getInt(LoginStreakService.DEFAULT_REQUIRED_PLAY_MINUTES));
    }

    private static List<String> strings(ConfigurationNode node, UnaryOperator<String> normalise) {
        return node.childrenList().stream().map(child -> child.getString(""))
                .map(normalise).filter(value -> !value.isBlank()).toList();
    }

    public MessageTemplates messages() { return messages; }
    public String getRedisHost() { return redisHost; }
    public int getRedisPort() { return redisPort; }
    public String getRedisPassword() { return redisPassword; }
    public String getRedisChannel() { return redisChannel; }
    public String getPunishmentWebhookUrl() { return punishmentWebhookUrl; }
    public String getStaffChatFormat() { return messages.get("staff-chat.format"); }
    public String getStaffChatDiscordWebhookUrl() { return staffChatDiscordWebhookUrl; }
    public String getStaffChatDiscordAvatarUrl() { return staffChatDiscordAvatarUrl; }
    public String getMsgOutgoingFormat() { return messages.get("private-messages.outgoing-format"); }
    public String getMsgIncomingFormat() { return messages.get("private-messages.incoming-format"); }
    public String getMsgSpyFormat() { return messages.get("private-messages.spy-format"); }
    public String getMsgPlayerNotFound() { return messages.get("private-messages.player-not-found"); }
    public String getMsgNoReplyTarget() { return messages.get("private-messages.no-reply-target"); }
    public String getMsgSelfError() { return messages.get("private-messages.self-error"); }
    public boolean isMsgIncomingSoundEnabled() { return msgIncomingSoundEnabled; }
    public String getMsgIncomingSoundKey() { return msgIncomingSoundKey; }
    public float getMsgIncomingSoundVolume() { return msgIncomingSoundVolume; }
    public float getMsgIncomingSoundPitch() { return msgIncomingSoundPitch; }
    public String getMetricsBind() { return metricsBind; }
    public int getMetricsPort() { return metricsPort; }
    public int getApiPort() { return apiPort; }
    public boolean isPublicChatEnabled() { return publicChatEnabled; }
    public String getPublicChatStream() { return publicChatStream; }
    public int getPublicChatReplayMessages() { return publicChatReplayMessages; }
    public int getPublicChatMaxConnections() { return publicChatMaxConnections; }
    public int getPublicChatMaxConnectionsPerIp() { return publicChatMaxConnectionsPerIp; }
    public List<String> getPublicChatAllowedOrigins() { return publicChatAllowedOrigins; }
    public List<String> getIgnoredServers() { return ignoredServers; }
    static String normaliseSilentJoinHost(String host) {
        if (host == null) return "";
        String name = host.strip().toLowerCase(Locale.ROOT);
        int end = name.length();
        while (end > 0 && name.charAt(end - 1) == '.') end--;
        return name.substring(0, end);
    }

    public List<String> getSilentJoinHosts() { return silentJoinHosts; }
    public String getFirstJoinFormat() { return messages.get("join-leave-messages.first-join"); }
    public String getDiscordWebhookUrl() { return discordWebhookUrl; }
    public String getDiscordJoinFormat() { return messages.get("join-leave-messages.discord.join"); }
    public String getDiscordLeaveFormat() { return messages.get("join-leave-messages.discord.leave"); }
    public String getDiscordSwapFormat() { return messages.get("join-leave-messages.discord.swap"); }
    public String getDiscordFirstJoinFormat() { return messages.get("join-leave-messages.discord.first-join"); }
    public String getDbUrl() { return dbUrl; }
    public String getDbUsername() { return dbUsername; }
    public String getDbPassword() { return dbPassword; }
    public boolean isUpdateEnabled() { return updateEnabled; }
    public long getUpdateCheckIntervalHours() { return updateCheckIntervalHours; }
    public boolean isUpdateIncludePrereleases() { return updateIncludePrereleases; }
    public String getUpdateGithubRepo() { return updateGithubRepo; }
    public String getUpdateGithubToken() { return updateGithubToken; }
    public boolean isVoicechatCrossServerEnabled() { return voicechatCrossServerEnabled; }
    public long getVoicechatPlayerHomeTtlSeconds() { return voicechatPlayerHomeTtlSeconds; }
    public int getLoginStreakResetHourUtc() { return loginStreakResetHourUtc; }
    public int getLoginStreakRequiredPlaySeconds() { return loginStreakRequiredPlaySeconds; }
}
