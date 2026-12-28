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
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.entity.Player;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import static crabcraft.net.crabUtilities.moderation.ModerationMessages.name;
import static net.kyori.adventure.text.minimessage.tag.resolver.Placeholder.component;
import static net.kyori.adventure.text.minimessage.tag.resolver.Placeholder.unparsed;

@SuppressWarnings("UnstableApiUsage")
public final class PunishmentDialog implements PluginMessageListener {
    private final CrabUtilities plugin;

    public PunishmentDialog(CrabUtilities plugin) {
        this.plugin = plugin;
    }

    private Component text(String key, TextColor color, TagResolver... fields) {
        return plugin.messages().render("punishments." + key, fields).colorIfAbsent(color);
    }

    private Component label(String key, Component value) {
        return text(key, CrabMessages.ACCENT).append(CrabMessages.accent(": ")).append(value);
    }

    private static TagResolver id(int value) {
        return unparsed("id", Integer.toString(value));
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
        inputs.add(DialogInput.text("reason", text("editor.reason", CrabMessages.HIGHLIGHT))
                .initial(edit.reason()).width(300).maxLength(PunishmentEdit.MAX_REASON)
                .multiline(TextDialogInput.MultilineOptions.create(null, 54)).build());
        if (edit.remaining() != null) {
            body.add(DialogBody.plainMessage(text("editor.remaining", CrabMessages.TEXT,
                    unparsed("remaining", edit.remaining())), 300));
            body.add(DialogBody.plainMessage(text("editor.hint", CrabMessages.MUTED), 300));
            inputs.add(DialogInput.text("duration", text("editor.duration", CrabMessages.HIGHLIGHT))
                    .width(300).maxLength(PunishmentEdit.MAX_DURATION).build());
        }

        var save = button(player, text("buttons.save", CrabMessages.SUCCESS), 120, view -> {
            String reason = view.getText("reason");
            String duration = edit.remaining() == null ? "" : Objects.toString(view.getText("duration"), "");
            if (reason == null || reason.isBlank() || reason.length() > PunishmentEdit.MAX_REASON
                    || duration.length() > PunishmentEdit.MAX_DURATION) {
                player.sendMessage(text("editor.invalid-input", CrabMessages.ERROR));
                return;
            }
            var submission = new PunishmentEdit.Save(edit.token(), reason.replaceAll("\\R", " "), duration);
            player.sendPluginMessage(plugin, PunishmentEdit.CHANNEL, PunishmentEdit.encode(submission));
        });

        player.showDialog(Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(text("editor.title", CrabMessages.HIGHLIGHT, id(edit.id())))
                        .body(body).inputs(inputs).canCloseWithEscape(true).build())
                .type(DialogType.confirmation(
                        save,
                        ActionButton.create(text("buttons.cancel", CrabMessages.ERROR), null, 100, null)))));
    }

    private void history(Player player, PunishmentEdit.Open request) {
        var page = request.history();
        var buttons = new ArrayList<ActionButton>();
        for (int i = 0; i < page.entries().size(); i++) {
            int index = i;
            var entry = page.entries().get(i);
            Component label = text("history.entry", CrabMessages.TEXT, id(entry.id()),
                    component("type", CrabMessages.highlight(entry.type())), unparsed("status", entry.status()),
                    component("issued_at", CrabMessages.muted(entry.date())));
            buttons.add(button(player, label, 300, view -> detail(player, request, index)));
        }
        if (page.page() > 0) {
            buttons.add(button(player, text("buttons.previous", CrabMessages.TEXT), 150,
                    view -> submit(player, request, "previous", 0, "")));
        }
        if (page.hasNext()) {
            buttons.add(button(player, text("buttons.next", CrabMessages.TEXT), 150,
                    view -> submit(player, request, "next", 0, "")));
        }
        Component hint = page.entries().isEmpty() ? text("history.empty", CrabMessages.MUTED)
                : text("history.page", CrabMessages.MUTED, unparsed("page", Integer.toString(page.page() + 1)));
        var base = DialogBase.builder(text("history.title", CrabMessages.HIGHLIGHT,
                        component("player", name(request.player()))))
                .body(List.of(DialogBody.plainMessage(hint, 300))).canCloseWithEscape(true).build();
        player.showDialog(Dialog.create(builder -> builder.empty().base(base)
                .type(buttons.isEmpty() ? DialogType.notice(close()) : DialogType.multiAction(buttons, close(), 1))));
    }

    private void detail(Player player, PunishmentEdit.Open request, int index) {
        var entry = request.history().entries().get(index);
        var body = new ArrayList<DialogBody>();
        body.add(DialogBody.plainMessage(name(request.player())
                .append(CrabMessages.text("  ·  " + entry.status()))));
        body.add(DialogBody.plainMessage(label("history.issued-by", name(entry.staff()))
                .append(CrabMessages.muted("  ·  " + entry.date())), 300));
        body.add(DialogBody.plainMessage(label("history.reason", CrabMessages.text(entry.reason())), 300));
        if (entry.expiry() != null) {
            body.add(DialogBody.plainMessage(label("history.expiry", CrabMessages.text(entry.expiry())), 300));
        }
        if (entry.removedAt() != null || entry.removedBy() != null) {
            Component actor = entry.removedBy() == null
                    ? text("history.unknown-staff", CrabMessages.TEXT) : name(entry.removedBy());
            if (entry.removedAt() != null) actor = actor.append(CrabMessages.muted("  ·  " + entry.removedAt()));
            body.add(DialogBody.plainMessage(label("history.undone-by", actor), 300));
        }
        if (entry.removalReason() != null) {
            body.add(DialogBody.plainMessage(label("history.undo-reason", CrabMessages.text(entry.removalReason())), 300));
        }
        var buttons = new ArrayList<ActionButton>();
        buttons.add(button(player, text("buttons.back", CrabMessages.TEXT), 94, view -> history(player, request)));
        if (entry.canEdit()) {
            buttons.add(button(player, text("buttons.edit", CrabMessages.HIGHLIGHT), 94,
                    view -> submit(player, request, "edit", index, "")));
        }
        if (entry.canUndo()) {
            buttons.add(button(player, text("buttons.undo", CrabMessages.ERROR), 94, view -> confirmUndo(player, request, index)));
        }
        var base = DialogBase.builder(text("history.details", CrabMessages.HIGHLIGHT,
                        unparsed("type", entry.type()), id(entry.id())))
                .body(body).canCloseWithEscape(true).build();
        player.showDialog(Dialog.create(builder -> builder.empty().base(base)
                .type(DialogType.multiAction(buttons, close(), buttons.size()))));
    }

    private void confirmUndo(Player player, PunishmentEdit.Open request, int index) {
        var entry = request.history().entries().get(index);
        var base = DialogBase.builder(text("undo.title", CrabMessages.HIGHLIGHT,
                        unparsed("type", entry.type()), id(entry.id())))
                .body(List.of(DialogBody.plainMessage(label("undo.player", name(request.player()))),
                        DialogBody.plainMessage(label("undo.original-reason", CrabMessages.text(entry.reason())), 300)))
                .inputs(List.of(DialogInput.text("reason", text("undo.reason", CrabMessages.HIGHLIGHT))
                        .width(300).maxLength(PunishmentEdit.MAX_REASON).build()))
                .canCloseWithEscape(true).build();
        var confirm = button(player, text("buttons.confirm", CrabMessages.ERROR), 120,
                view -> submit(player, request, "undo", index, Objects.toString(view.getText("reason"), "").strip()));
        var cancel = button(player, text("buttons.cancel", CrabMessages.TEXT), 100, view -> detail(player, request, index));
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

    private ActionButton close() {
        return ActionButton.create(text("buttons.close", CrabMessages.TEXT), null, 100, null);
    }
}
