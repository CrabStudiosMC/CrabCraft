package crabcraft.net.crabUtilities.settings;

import crabcraft.net.crabUtilities.CrabMessages;
import crabcraft.net.crabUtilities.tags.TagsDialog;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.UUID;

/** Each click applies one preference and refreshes the open menu. */
@SuppressWarnings("UnstableApiUsage")
public class SettingsDialog {

    private static final int BUTTON_WIDTH = 144;
    private static final int ROW_WIDTH = BUTTON_WIDTH * 2 + 2;

    private final PlayerSettingsService settingsService;
    private final TagsDialog tags;

    public SettingsDialog(PlayerSettingsService settingsService, TagsDialog tags) {
        this.settingsService = settingsService;
        this.tags = tags;
    }

    public static Component title(Player player) {
        return Component.object(player).append(CrabMessages.accent(" Your Settings"));
    }

    public void open(Player player) {
        UUID id = player.getUniqueId();
        long generation = tags.begin(player);
        PlayerSettings current = settingsService.get(id);
        PhantomMode next = switch (current.phantomMode()) {
            case OFF -> PhantomMode.ON;
            case ON -> PhantomMode.SAFE;
            case SAFE -> PhantomMode.OFF;
        };

        DialogBase base = DialogBase.builder(title(player))
                .body(List.of(
                        // Centre the headings over the two buttons using Minecraft's default font.
                        DialogBody.plainMessage(CrabMessages.highlight("   Gameplay" + " ".repeat(22) + "Communication"), ROW_WIDTH)))
                .pause(false).canCloseWithEscape(true)
                .afterAction(DialogBase.DialogAfterAction.NONE).build();

        List<ActionButton> buttons = List.of(
                setting(player, generation, "Phantoms", CrabMessages.mini(current.phantomMode().coloredLabel()),
                        "Cycle through On, Don’t attack and Off.\nDon’t attack lets phantoms spawn without hurting you.",
                        () -> settingsService.setPhantomMode(id, next)),
                setting(player, generation, "Chat Pings", onOff(current.mentionPings()),
                        "Play a sound when someone mentions you in chat.",
                        () -> settingsService.setMentionPings(id, !current.mentionPings())),
                setting(player, generation, "Locator Bar", onOff(current.locatorBar()),
                        "Show other players on your locator bar.",
                        () -> settingsService.setLocatorBar(id, !current.locatorBar())),
                setting(player, generation, "Private Messages", onOff(current.acceptMessages()),
                        "Allow other players to send you private messages.",
                        () -> settingsService.setAcceptingMessages(id, !current.acceptMessages())),
                setting(player, generation, "Coordinates", onOff(current.coordinateHud()),
                        "Show your coordinates and facing direction above the hotbar.",
                        () -> settingsService.setCoordinateHud(id, !current.coordinateHud())),
                setting(player, generation, "Bingo Messages", onOff(current.bingoMessages()),
                        "Show a chat message when you complete a Bingo task.",
                        () -> settingsService.setBingoMessages(id, !current.bingoMessages())),
                setting(player, generation, "Show prefix", onOff(current.showPrefix()),
                        "Show or hide your prefix in TAB.",
                        () -> settingsService.setShowPrefix(id, !current.showPrefix())),
                ActionButton.create(tags.settingsLabel(id), CrabMessages.text("Choose an unlocked tag to display before your name in TAB."),
                        BUTTON_WIDTH, tags.click(player, generation, () -> tags.open(player))));

        player.showDialog(Dialog.create(builder -> builder.empty().base(base)
                .type(DialogType.multiAction(buttons, tags.done(player, generation, ROW_WIDTH), 2))));
    }

    private ActionButton setting(Player player, long generation, String name, Component value,
                                 String tooltip, Runnable change) {
        Component label = CrabMessages.text(name).append(CrabMessages.muted(" · ")).append(value);
        return ActionButton.create(label, CrabMessages.text(tooltip), BUTTON_WIDTH, tags.click(player, generation, () -> {
            if (!settingsService.isLoaded(player.getUniqueId())) return;
            change.run();
            TagsDialog.ping(player);
            open(player);
        }));
    }

    private static Component onOff(boolean enabled) {
        return enabled ? CrabMessages.success("On") : CrabMessages.error("Off");
    }
}
