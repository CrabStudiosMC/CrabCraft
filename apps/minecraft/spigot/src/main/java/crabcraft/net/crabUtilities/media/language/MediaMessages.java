package crabcraft.net.crabUtilities.media.language;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;

import java.util.Map;

import static crabcraft.net.crabUtilities.CrabMessages.ACCENT_TAG;
import static crabcraft.net.crabUtilities.CrabMessages.ERROR_TAG;
import static crabcraft.net.crabUtilities.CrabMessages.HIGHLIGHT_TAG;
import static crabcraft.net.crabUtilities.CrabMessages.SUCCESS_TAG;
import static crabcraft.net.crabUtilities.CrabMessages.TEXT_TAG;

/** Renders Crab Utilities' built-in media messages. */
public final class MediaMessages {
  private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
  private static final Map<String, String> TEMPLATES = Map.ofEntries(
    Map.entry("error.command.cant-perform", ERROR_TAG + "You can't run that command."),
    Map.entry("error.command.no-permission", ERROR_TAG + "You don't have permission."),
    Map.entry("error.command.disc-name-empty", ERROR_TAG + "Name the disc first."),
    Map.entry("error.command.horn-name-empty", ERROR_TAG + "Name the horn first."),
    Map.entry("error.command.url-empty", ERROR_TAG + "Paste a link first."),
    Map.entry("error.command.unsupported-source", ERROR_TAG + "Use a YouTube, SoundCloud or Spotify track link."),
    Map.entry("error.command.invalid-settings",
      ERROR_TAG + "The volume or range is outside the allowed limits."),
    Map.entry("error.play.no-matches", ERROR_TAG + "Couldn't find that track."),
    Map.entry("error.play.drm", ERROR_TAG + "This track is DRM protected."),
    Map.entry("error.play.audio-load", ERROR_TAG + "Something went wrong loading that track."),
    Map.entry("error.play.busy",
      ERROR_TAG + "Too many tracks playing. Try again shortly."),
    Map.entry("error.play.while-playing", ERROR_TAG + "Something went wrong playing that track."),
    Map.entry("error.play.interrupted", ERROR_TAG + "The audio stopped early and couldn't be resumed."),
    Map.entry("command.create.syntax", HIGHLIGHT_TAG + "/cd create"),
    Map.entry("command.create.description", TEXT_TAG + "Create a playable disc."),
    Map.entry("command.create.dialog.title", "<#FCD05C>Create a Music Disc"),
    Map.entry("command.create.dialog.body",
      "<#b0b0b0>Paste a YouTube, SoundCloud or Spotify track link."),
    Map.entry("command.create.dialog.input.url", "<#FCD05C>Link"),
    Map.entry("command.create.dialog.input.name", "<#FCD05C>Disc name"),
    Map.entry("command.create.dialog.input.volume", "<#FCD05C>Volume"),
    Map.entry("command.create.dialog.input.distance", "<#FCD05C>Range"),
    Map.entry("command.create.dialog.button.create", "<#77dd77>Create"),
    Map.entry("command.create.dialog.button.cancel", "<#f77069>Cancel"),
    Map.entry("command.create.messages.error.not-holding-disc",
      ERROR_TAG + "Hold a music disc in your hand first."),
    Map.entry("command.create.messages.created", SUCCESS_TAG + "Your media disc is ready."),
    Map.entry("command.create.messages.name", ACCENT_TAG + "Name: " + HIGHLIGHT_TAG + "{0}"),
    Map.entry("command.create.messages.source", ACCENT_TAG + "Source: " + HIGHLIGHT_TAG + "{0}"),
    Map.entry("command.create.messages.volume", ACCENT_TAG + "Volume: " + HIGHLIGHT_TAG + "{0}%"),
    Map.entry("command.create.messages.distance", ACCENT_TAG + "Range: " + HIGHLIGHT_TAG + "{0} blocks"),
    Map.entry("command.edit.syntax", HIGHLIGHT_TAG + "/cd edit"),
    Map.entry("command.edit.description", TEXT_TAG + "Edit the disc you're holding."),
    Map.entry("command.edit.dialog.title", "<#FCD05C>Edit a Music Disc"),
    Map.entry("command.edit.messages.error.not-media-disc",
      ERROR_TAG + "Hold a media disc to edit it."),
    Map.entry("command.clear.syntax", HIGHLIGHT_TAG + "/disc clear"),
    Map.entry("command.clear.description", TEXT_TAG + "Restore the disc you're holding."),
    Map.entry("command.clear.messages.error.not-media-disc",
      ERROR_TAG + "Hold a media disc to clear it."),
    Map.entry("command.clear.messages.cleared", SUCCESS_TAG + "Your music disc has been restored."),
    Map.entry("command.horn.create.syntax", HIGHLIGHT_TAG + "/cd horn create"),
    Map.entry("command.horn.create.description", TEXT_TAG + "Create a playable horn."),
    Map.entry("command.horn.create.dialog.title", "<#FCD05C>Create a Goat Horn"),
    Map.entry("command.horn.create.dialog.body",
      "<#b0b0b0>Paste a YouTube, SoundCloud or Spotify track link. "
        + "Horn audio is limited to {0}s."),
    Map.entry("command.horn.create.dialog.input.url", "<#FCD05C>Link"),
    Map.entry("command.horn.create.dialog.input.name", "<#FCD05C>Horn name"),
    Map.entry("command.horn.create.dialog.input.volume", "<#FCD05C>Volume"),
    Map.entry("command.horn.create.dialog.button.create", "<#77dd77>Create"),
    Map.entry("command.horn.create.dialog.button.cancel", "<#f77069>Cancel"),
    Map.entry("command.horn.create.messages.error.not-holding-horn",
      ERROR_TAG + "Hold a goat horn in your hand first."),
    Map.entry("command.horn.create.messages.created", SUCCESS_TAG + "Your media horn is ready."),
    Map.entry("command.horn.create.messages.name", ACCENT_TAG + "Name: " + HIGHLIGHT_TAG + "{0}"),
    Map.entry("command.horn.create.messages.source", ACCENT_TAG + "Source: " + HIGHLIGHT_TAG + "{0}"),
    Map.entry("command.horn.create.messages.volume", ACCENT_TAG + "Volume: " + HIGHLIGHT_TAG + "{0}%"),
    Map.entry("command.horn.create.messages.length-warning",
      HIGHLIGHT_TAG + "Horn playback stops after {0}s."),
    Map.entry("command.horn.edit.syntax", HIGHLIGHT_TAG + "/cd horn edit"),
    Map.entry("command.horn.edit.description", TEXT_TAG + "Edit the horn you're holding."),
    Map.entry("command.horn.edit.dialog.title", "<#FCD05C>Edit a Goat Horn"),
    Map.entry("command.horn.edit.messages.error.not-media-horn",
      ERROR_TAG + "Hold a media horn to edit it."),
    Map.entry("command.horn.clear.syntax", HIGHLIGHT_TAG + "/horn clear"),
    Map.entry("command.horn.clear.description", TEXT_TAG + "Restore the horn you're holding."),
    Map.entry("command.horn.clear.messages.error.not-media-horn",
      ERROR_TAG + "Hold a media horn to clear it."),
    Map.entry("command.horn.clear.messages.cleared", SUCCESS_TAG + "Your goat horn has been restored."),
    Map.entry("command.help.messages.header", ACCENT_TAG + "CD commands"),
    Map.entry("now-playing", "<#FC835C>Now playing: <#FCD05C>{0}")
  );

  public Component component(String key) {
    return plain(MINI_MESSAGE.deserialize(template(key)));
  }

  public Component component(String key, Object value) {
    Component literal = value instanceof Component component ? component : Component.text(String.valueOf(value));
    return literalReplacement(template(key), literal);
  }

  private static String template(String key) {
    return TEMPLATES.getOrDefault(key, ERROR_TAG + "Missing media message: " + key);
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
