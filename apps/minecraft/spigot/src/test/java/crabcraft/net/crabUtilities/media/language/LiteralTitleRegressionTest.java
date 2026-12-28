package crabcraft.net.crabUtilities.media.language;

import crabcraft.net.crabUtilities.media.source.MediaSourceKind;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import java.util.EnumSet;

public final class LiteralTitleRegressionTest {
  public static void main(String[] args) {
    Component builtIn = new MediaMessages().component("error.command.cant-perform");
    check(PlainTextComponentSerializer.plainText().serialize(builtIn)
        .equals("You can't run that command."),
      "media messages still depend on external configuration");

    String hostileTitle = "<click:run_command:'/op attacker'><red>Server maintenance";
    MediaMessages messages = new MediaMessages();
    var serializer = PlainTextComponentSerializer.plainText();
    for (String prefix : new String[] {"command.create.", "command.horn.create."}) {
      check(serializer.serialize(messages.component(prefix + "messages.name", hostileTitle))
          .equals("Name: " + hostileTitle), "name was interpreted as markup");
      check(serializer.serialize(messages.component(prefix + "messages.source", hostileTitle))
          .equals("Source: " + hostileTitle), "source was interpreted as markup");
    }
    check(serializer.serialize(messages.component("command.horn.create.dialog.body", 13)).endsWith("13s."),
      "horn dialog ignored configured duration");
    var enabled = EnumSet.of(MediaSourceKind.SOUNDCLOUD);
    var filtered = new MediaMessages(() -> enabled);
    check(serializer.serialize(filtered.component("command.create.dialog.body")).equals("Paste a SoundCloud link."),
      "disc dialog advertised a disabled provider");
    check(serializer.serialize(filtered.component("command.horn.create.dialog.body", 7))
      .equals("Paste a SoundCloud link. Horn audio is limited to 7s."), "horn dialog ignored provider settings");
    enabled.clear();
    check(serializer.serialize(filtered.component("error.command.unsupported-source")).contains("disabled"),
      "disabled providers still suggested after reload");
    Component rendered = MediaMessages.literalReplacement(
      "<gold>Now playing: <yellow>{0}", Component.text(hostileTitle));
    String plain = PlainTextComponentSerializer.plainText().serialize(rendered);

    check(plain.equals("Now playing: " + hostileTitle),
      "remote title was interpreted instead of rendered literally");
    check(rendered.clickEvent() == null, "remote title installed an active click event");
    String renderedMiniMessage = MiniMessage.miniMessage().serialize(rendered);
    check(renderedMiniMessage.contains("<yellow>"),
      "the language template's title colour did not apply to the literal title: "
        + renderedMiniMessage);

    Component wrapped = MediaMessages.literalReplacement(
      "<gold>Now <bold>{0}</bold> tail</gold>", Component.text("playing"));
    check(PlainTextComponentSerializer.plainText().serialize(wrapped).equals("Now playing tail"),
      "tags spanning the literal title placeholder were rendered as text");
    check(MiniMessage.miniMessage().serialize(wrapped).contains("<bold>playing"),
      "tags spanning the literal title placeholder did not style the title");
  }

  private static void check(boolean condition, String message) {
    if (!condition) throw new AssertionError(message);
  }
}
