package crabcraft.net.crabUtilities;

import crabcraft.net.crabUtilities.afk.AfkManager;
import me.clip.placeholderapi.PlaceholderAPI;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * PlaceholderAPI bridge for nicknames, cosmetic AFK state and tags.
 * Values use in-memory lookups with no I/O.
 *
 * <p>Supported placeholders (under the {@code crabutilities} identifier
 * — register one expansion per Spigot, plugin name controls the prefix):
 * <ul>
 *   <li>{@code %crabutilities_nickname%} — styled nickname, falling back to the account name.</li>
 *   <li>{@code %crabutilities_nickname_stripped%} — plain nickname, falling back to the account name.</li>
 *   <li>{@code %crabutilities_afk%} — "yes" / "no".</li>
 *   <li>{@code %crabutilities_prefix%} — the visible LuckPerms prefix, also available as {@code %crabutilities_primary_tag%}.</li>
 *   <li>{@code %crabutilities_secondary_tag%} — the equipped collectible, also available as {@code %crabutilities_tag%}.</li>
 * </ul>
 */
public class CrabUtilitiesExpansion extends PlaceholderExpansion {

    private static final String LUCKPERMS_PREFIX = "%luckperms_prefix%";

    private static final LegacyComponentSerializer NICKNAME_SERIALIZER = LegacyComponentSerializer.builder()
            .character('§')
            .hexColors()
            .useUnusualXRepeatedCharacterHexFormat()
            .build();

    private final CrabUtilities plugin;
    private final AfkManager afkManager;

    public CrabUtilitiesExpansion(CrabUtilities plugin, AfkManager afkManager) {
        this.plugin = plugin;
        this.afkManager = afkManager;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "crabutilities";
    }

    @Override
    public @NotNull String getAuthor() {
        return "Max";
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getDescription().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public @Nullable String onRequest(OfflinePlayer player, @NotNull String params) {
        if (params.equalsIgnoreCase("afk")) {
            return player != null && afkManager != null && afkManager.isAfk(player.getUniqueId())
                    ? "yes" : "no";
        }
        if (player == null) return "";
        if (params.equalsIgnoreCase("prefix") || params.equalsIgnoreCase("primary_tag")) {
            var settings = plugin.getPlayerSettingsService();
            if (settings == null || !settings.isPrefixVisible(player.getUniqueId())) return "";
            String prefix = PlaceholderAPI.setPlaceholders(player, LUCKPERMS_PREFIX);
            return prefix.isBlank() || LUCKPERMS_PREFIX.equals(prefix) ? "" : prefix;
        }
        if (params.equals("nickname") || params.equals("nickname_stripped")) {
            Component nickname = NicknameComponentResolver.forUniqueId(player.getUniqueId());
            if (nickname != null) {
                return params.equals("nickname_stripped")
                        ? PlainTextComponentSerializer.plainText().serialize(nickname)
                        : NICKNAME_SERIALIZER.serialize(nickname);
            }
            String name = player.getName();
            return name == null ? "" : name;
        }
        if (params.equalsIgnoreCase("secondary_tag") || params.equalsIgnoreCase("tag")) {
            return plugin.getTagPlaceholder(player.getUniqueId());
        }
        return null;
    }
}
