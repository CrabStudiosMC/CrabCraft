package crabcraft.net.crabUtilities.moderation;

import crabcraft.net.crabUtilities.CrabMessages;
import crabcraft.net.crabUtilities.CrabUtilities;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.TextDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import org.bukkit.entity.Player;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import static crabcraft.net.crabUtilities.moderation.ModerationMessages.name;
import static crabcraft.net.crabUtilities.moderation.ModerationMessages.punishmentId;

@SuppressWarnings("UnstableApiUsage")
public final class PunishmentDialog implements PluginMessageListener {
    private final CrabUtilities plugin;

    public PunishmentDialog(CrabUtilities plugin) {
        this.plugin = plugin;
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!PunishmentEdit.CHANNEL.equals(channel)) return;
        var edit = PunishmentEdit.decode(message, PunishmentEdit.Open.class);
        if (edit == null || edit.token() == null || edit.player() == null) return;
        if (edit.history() != null) {
            history(player, edit);
            return;
        }
        if (edit.type() == null || edit.reason() == null || edit.reason().length() > PunishmentEdit.MAX_REASON) return;

        var body = new ArrayList<DialogBody>();
        body.add(DialogBody.plainMessage(name(edit.player())
                .append(CrabMessages.text("  ·  " + edit.type()))));
        var inputs = new ArrayList<DialogInput>();
        inputs.add(DialogInput.text("reason", CrabMessages.highlight("Reason"))
                .initial(edit.reason()).width(300).maxLength(PunishmentEdit.MAX_REASON)
                .multiline(TextDialogInput.MultilineOptions.create(null, 54)).build());
        if (edit.remaining() != null) {
            body.add(DialogBody.plainMessage(CrabMessages.text("Remaining time  ·  " + edit.remaining()), 300));
            body.add(DialogBody.plainMessage(CrabMessages.muted(
                    "Leave the duration blank to keep the expiry. Enter a new duration from now (e.g. 1d30m) or permanent."), 300));
            inputs.add(DialogInput.text("duration", CrabMessages.highlight("New duration"))
                    .width(300).maxLength(PunishmentEdit.MAX_DURATION).build());
        }

        var save = button(player, CrabMessages.success("Save changes"), 120, view -> {
            String reason = view.getText("reason");
            String duration = edit.remaining() == null ? "" : Objects.toString(view.getText("duration"), "");
            if (reason == null || reason.isBlank() || reason.length() > PunishmentEdit.MAX_REASON
                    || duration.length() > PunishmentEdit.MAX_DURATION) {
                player.sendMessage(CrabMessages.error("Enter a reason and check the length of your changes."));
                return;
            }
            var submission = new PunishmentEdit.Save(edit.token(), reason.replaceAll("\\R", " "), duration);
            player.sendPluginMessage(plugin, PunishmentEdit.CHANNEL, PunishmentEdit.encode(submission));
        });

        player.showDialog(Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(CrabMessages.highlight("Edit punishment ").append(punishmentId(edit.id())))
                        .body(body).inputs(inputs).canCloseWithEscape(true).build())
                .type(DialogType.confirmation(
                        save,
                        ActionButton.create(CrabMessages.error("Cancel"), null, 100, null)))));
    }

    private void history(Player player, PunishmentEdit.Open request) {
        var page = request.history();
        var buttons = new ArrayList<ActionButton>();
        for (int i = 0; i < page.entries().size(); i++) {
            int index = i;
            var entry = page.entries().get(i);
            Component label = punishmentId(entry.id()).append(CrabMessages.highlight("  " + entry.type()))
                    .append(CrabMessages.text("  ·  " + entry.status()))
                    .append(CrabMessages.muted("  ·  " + entry.date()));
            buttons.add(button(player, label, 300, view -> detail(player, request, index)));
        }
        if (page.page() > 0) {
            buttons.add(button(player, CrabMessages.text("Previous page"), 150,
                    view -> submit(player, request, "previous", 0, "")));
        }
        if (page.hasNext()) {
            buttons.add(button(player, CrabMessages.text("Next page"), 150,
                    view -> submit(player, request, "next", 0, "")));
        }
        Component hint = page.entries().isEmpty() ? CrabMessages.muted("No punishments on record.")
                : CrabMessages.muted("Page " + (page.page() + 1) + "  ·  Select a punishment to view details.");
        var base = DialogBase.builder(CrabMessages.highlight("Punishment history for ").append(name(request.player())))
                .body(List.of(DialogBody.plainMessage(hint, 300))).canCloseWithEscape(true).build();
        player.showDialog(Dialog.create(builder -> builder.empty().base(base)
                .type(buttons.isEmpty() ? DialogType.notice(close()) : DialogType.multiAction(buttons, close(), 1))));
    }

    private void detail(Player player, PunishmentEdit.Open request, int index) {
        var entry = request.history().entries().get(index);
        var body = new ArrayList<DialogBody>();
        body.add(DialogBody.plainMessage(name(request.player())
                .append(CrabMessages.text("  ·  " + entry.status()))));
        body.add(DialogBody.plainMessage(CrabMessages.label("Issued by", name(entry.staff()))
                .append(CrabMessages.muted("  ·  " + entry.date())), 300));
        body.add(DialogBody.plainMessage(CrabMessages.label("Reason", entry.reason()), 300));
        if (entry.expiry() != null) {
            body.add(DialogBody.plainMessage(CrabMessages.label("Expiry", entry.expiry()), 300));
        }
        if (entry.removedAt() != null || entry.removedBy() != null) {
            Component actor = name(Objects.toString(entry.removedBy(), "Unknown"));
            if (entry.removedAt() != null) actor = actor.append(CrabMessages.muted("  ·  " + entry.removedAt()));
            body.add(DialogBody.plainMessage(CrabMessages.label("Undone by", actor), 300));
        }
        if (entry.removalReason() != null) {
            body.add(DialogBody.plainMessage(CrabMessages.label("Undo reason", entry.removalReason()), 300));
        }
        var buttons = new ArrayList<ActionButton>();
        buttons.add(button(player, CrabMessages.text("Back"), 94, view -> history(player, request)));
        if (entry.canEdit()) {
            buttons.add(button(player, CrabMessages.highlight("Edit"), 94,
                    view -> submit(player, request, "edit", index, "")));
        }
        if (entry.canUndo()) {
            buttons.add(button(player, CrabMessages.error("Undo"), 94, view -> confirmUndo(player, request, index)));
        }
        var base = DialogBase.builder(CrabMessages.highlight(entry.type() + " ").append(punishmentId(entry.id())))
                .body(body).canCloseWithEscape(true).build();
        player.showDialog(Dialog.create(builder -> builder.empty().base(base)
                .type(DialogType.multiAction(buttons, close(), buttons.size()))));
    }

    private void confirmUndo(Player player, PunishmentEdit.Open request, int index) {
        var entry = request.history().entries().get(index);
        var base = DialogBase.builder(CrabMessages.highlight("Undo " + entry.type() + " ")
                        .append(punishmentId(entry.id())).append(CrabMessages.highlight("?")))
                .body(List.of(DialogBody.plainMessage(CrabMessages.label("Player", name(request.player()))),
                        DialogBody.plainMessage(CrabMessages.label("Original reason", entry.reason()), 300)))
                .inputs(List.of(DialogInput.text("reason", CrabMessages.highlight("Undo reason (optional)"))
                        .width(300).maxLength(PunishmentEdit.MAX_REASON).build()))
                .canCloseWithEscape(true).build();
        var confirm = button(player, CrabMessages.error("Confirm undo"), 120,
                view -> submit(player, request, "undo", index, Objects.toString(view.getText("reason"), "").strip()));
        var cancel = button(player, CrabMessages.text("Cancel"), 100, view -> detail(player, request, index));
        player.showDialog(Dialog.create(builder -> builder.empty().base(base)
                .type(DialogType.confirmation(confirm, cancel))));
    }

    private void submit(Player player, PunishmentEdit.Open request, String action, int index, String reason) {
        if (reason.length() > PunishmentEdit.MAX_REASON) return;
        var save = new PunishmentEdit.Save(request.token(), reason, "", action, index);
        player.sendPluginMessage(plugin, PunishmentEdit.CHANNEL, PunishmentEdit.encode(save));
    }

    private ActionButton button(Player player, Component label, int width, Consumer<DialogResponseView> click) {
        var action = DialogAction.customClick((view, audience) -> {
            if (audience == player && player.isOnline() && plugin.isEnabled() && view != null) click.accept(view);
        }, ClickCallback.Options.builder().uses(1).lifetime(PunishmentEdit.LIFETIME).build());
        return ActionButton.create(label, null, width, action);
    }

    private static ActionButton close() {
        return ActionButton.create(CrabMessages.text("Close"), null, 100, null);
    }
}
