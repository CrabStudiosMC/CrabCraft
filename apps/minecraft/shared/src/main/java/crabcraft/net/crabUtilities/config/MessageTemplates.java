package crabcraft.net.crabUtilities.config;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

import java.util.Map;
import java.util.Objects;

/** One immutable messages.yml snapshot, also safe for asynchronous chat and login events. */
public final class MessageTemplates {
    private static final MiniMessage MINI = MiniMessage.miniMessage();
    private final Map<String, String> templates;

    public MessageTemplates(Map<String, String> templates) {
        this.templates = Map.copyOf(templates);
    }

    public String get(String key) {
        return Objects.requireNonNull(templates.get(key), () -> "Missing message " + key);
    }

    public String getOrDefault(String key, String fallback) {
        return templates.getOrDefault(key, fallback);
    }

    /** Pass player input through literal or component resolvers, never as part of the template. */
    public Component render(String key, TagResolver... placeholders) {
        return MINI.deserialize(get(key), placeholders);
    }
}
