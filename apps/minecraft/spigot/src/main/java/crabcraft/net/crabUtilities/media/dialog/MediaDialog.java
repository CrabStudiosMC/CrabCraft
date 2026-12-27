package crabcraft.net.crabUtilities.media.dialog;

import crabcraft.net.crabUtilities.media.MediaFeature;
import crabcraft.net.crabUtilities.media.item.MediaItemCodec;
import crabcraft.net.crabUtilities.media.item.PlayableItemWriter;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.event.ClickCallback;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/** Discs and horns share the same form. Only discs have a range control. */
@SuppressWarnings("UnstableApiUsage")
public final class MediaDialog {
  private MediaDialog() {}

  public static void open(Player player, boolean horn, boolean edit) {
    var feature = MediaFeature.get();
    var messages = feature.getMessages();
    var config = feature.getMediaConfig().discs();
    String prefix = horn ? "command.horn." : "command.";
    String action = edit ? "edit" : "create";
    var held = player.getInventory().getItemInMainHand();
    String url = "";
    String name = "";
    float volume = 1f;
    int distance = config.defaultRange();

    if (horn) {
      if (edit && MediaItemCodec.isHorn(held)) {
        var data = MediaItemCodec.readHorn(held);
        url = data.source();
        name = data.storedName();
        volume = data.volume();
      } else if (edit || !MediaItemCodec.isGoatHornHeld(player)) {
        player.sendMessage(messages.component(edit ? "command.horn.edit.messages.error.not-media-horn"
          : "command.horn.create.messages.error.not-holding-horn"));
        return;
      }
    } else {
      if (edit && MediaItemCodec.isDisc(held)) {
        var data = MediaItemCodec.readDisc(held);
        url = data.source();
        name = data.storedName();
        volume = data.volume();
        if (data.range() > 0) distance = Math.clamp(data.range(), config.min(), config.max());
      } else if (edit || !MediaItemCodec.isMusicDiscHeld(player)) {
        player.sendMessage(messages.component(edit ? "command.edit.messages.error.not-media-disc"
          : "command.create.messages.error.not-holding-disc"));
        return;
      }
    }

    String form = prefix + "create.dialog.";
    List<DialogInput> inputs = new ArrayList<>(4);
    inputs.add(DialogInput.text("url", messages.component(form + "input.url"))
      .initial(url).maxLength(512).width(300).build());
    inputs.add(DialogInput.text("name", messages.component(form + "input.name"))
      .initial(name).maxLength(64).width(300).build());
    inputs.add(DialogInput.numberRange("volume", messages.component(form + "input.volume"), 0f, 200f)
      .step(5f).initial((float) Math.clamp(Math.round(volume * 100), 0, 200))
      .labelFormat("%s: %s%%").width(300).build());
    if (!horn) {
      inputs.add(DialogInput.numberRange("distance", messages.component(form + "input.distance"),
          (float) config.min(), (float) config.max()).step(1f).initial((float) distance)
        .labelFormat("%s: %s blocks").width(300).build());
    }
    var body = horn ? messages.component(form + "body", feature.getMediaConfig().horns().maxSeconds())
      : messages.component(form + "body");
    player.showDialog(Dialog.create(builder -> builder.empty()
      .base(DialogBase.builder(messages.component(prefix + action + ".dialog.title"))
        .body(List.of(DialogBody.plainMessage(body))).inputs(inputs).canCloseWithEscape(true).build())
      .type(DialogType.confirmation(
        ActionButton.create(messages.component(form + "button.cancel"), null, 100, null),
        ActionButton.create(messages.component(form + "button.create"), null, 100,
          DialogAction.customClick((view, audience) -> submit(view, audience, horn),
            ClickCallback.Options.builder().uses(1).build()))))));
  }

  private static void submit(DialogResponseView view, Audience audience, boolean horn) {
    if (!(audience instanceof Player player) || view == null) return;
    String url = view.getText("url");
    String name = view.getText("name");
    Float percent = view.getFloat("volume");
    float volume = percent == null ? 1f : percent / 100f;
    Float distance = horn ? null : view.getFloat("distance");
    Bukkit.getScheduler().runTask(MediaFeature.get().getJavaPlugin(), () -> {
      if (!player.isOnline()) return;
      if (horn) PlayableItemWriter.writeHorn(player, url, name, volume);
      else PlayableItemWriter.writeDisc(player, url, name, volume, distance == null ? 0 : Math.round(distance));
    });
  }
}
