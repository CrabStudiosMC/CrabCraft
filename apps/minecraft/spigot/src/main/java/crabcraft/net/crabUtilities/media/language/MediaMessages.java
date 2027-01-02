package crabcraft.net.crabUtilities.media.language;

import crabcraft.net.crabUtilities.config.MessageTemplates;
import crabcraft.net.crabUtilities.config.ModuleConfigManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;

import static crabcraft.net.crabUtilities.CrabMessages.ERROR_TAG;

/** One snapshot of the media messages, including the operator's MiniMessage overrides. */
public final class MediaMessages {
  private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
  private final MessageTemplates messages;

  public MediaMessages(MessageTemplates messages) {
    this.messages = messages;
  }

  /** Standalone callers use the same bundled defaults without a running server. */
  public MediaMessages() {
    this(ModuleConfigManager.bundledMessages());
  }

  public Component component(String key) {
    return plain(MINI_MESSAGE.deserialize(template(key)));
  }

  public Component component(String key, Object value) {
    Component literal = value instanceof Component component ? component : Component.text(String.valueOf(value));
    return literalReplacement(template(key), literal);
  }

  private String template(String key) {
    return messages.getOrDefault("media." + key, ERROR_TAG + "Missing media message: " + key);
  }

  static Component literalReplacement(String template, Component replacement) {
    if (!template.contains("{0}")) {
      return plain(MINI_MESSAGE.deserialize(template)
        .append(Component.space())
        .append(replacement));
    }
    return plain(MINI_MESSAGE.deserialize(
      template.replace("{0}", "<literal-media-title>"),
      Placeholder.component("literal-media-title", replacement)
    ));
  }

  private static Component plain(Component component) {
    return component.decoration(TextDecoration.ITALIC, false);
  }
}
