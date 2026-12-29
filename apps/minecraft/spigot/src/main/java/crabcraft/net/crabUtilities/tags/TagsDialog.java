package crabcraft.net.crabUtilities.tags;

import crabcraft.net.crabUtilities.CrabMessages;
import crabcraft.net.crabUtilities.settings.SettingsDialog;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** One acknowledged, immediately applied picker shared by all tag entry points. */
@SuppressWarnings("UnstableApiUsage")
public final class TagsDialog implements Listener {

    private static final int PAGE_SIZE = 8;
    private static final Sound PING = Sound.sound(Key.key("minecraft:block.note_block.pling"),
            Sound.Source.MASTER, 0.25f, 1.6f);

    private final PaperTagService service;
    private final Map<UUID, Long> generations = new HashMap<>();
    private long nextGeneration;

    public TagsDialog(PaperTagService service) {
        this.service = service;
    }

    public Component settingsLabel(UUID playerId) {
        TagCache.Entry entry = service.cache().get(playerId);
        TagDefinition saved = entry == null ? null : entry.snapshot().selectedTag();
        Component icon = saved != null && saved.enabled() ? entry.icons().get(saved.id()) : null;
        Component label = Component.text("Tags", NamedTextColor.WHITE);
        return icon == null ? label : Component.empty().append(icon).append(Component.space()).append(label);
    }

    public void open(Player player) {
        service.runOnMain(() -> {
            if (service.isSelecting(player.getUniqueId())) {
                player.sendMessage(CrabMessages.muted("Your tag is still saving, please wait a moment."));
                return;
            }
            // Keep Settings active until the reply so Done can still cancel navigation.
            long generation = generations.computeIfAbsent(player.getUniqueId(), ignored -> ++nextGeneration);
            service.query(player, response -> {
                if (!current(player, generation)) return;
                if (response.status() == TagBridgeProtocol.Status.OK && response.snapshot() != null) {
                    show(player, -1);
                } else {
                    dismiss(player);
                    player.closeDialog();
                    player.sendMessage(CrabMessages.error("Tags are temporarily unavailable. Please try /tags again."));
                }
            });
        });
    }

    private void dismiss(Player player) {
        generations.remove(player.getUniqueId());
    }

    public void shutdown() {
        generations.clear();
    }

    private void show(Player player, int requestedPage) {
        TagCache.Entry entry = service.cache().get(player.getUniqueId());
        if (entry == null) {
            dismiss(player);
            player.closeDialog();
            player.sendMessage(CrabMessages.error("Your tags need refreshing. Please open /tags again."));
            return;
        }
        TagSnapshot snapshot = entry.snapshot();
        List<TagDefinition> tags = snapshot.ownedTags().stream().filter(TagDefinition::enabled)
                .sorted(Comparator.comparingInt(TagDefinition::sortOrder)
                        .thenComparing(TagDefinition::name).thenComparing(TagDefinition::id)).toList();
        TagDefinition saved = snapshot.selectedTag();
        int pages = Math.max(1, (tags.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        // Open on the equipped tag, then stay on the page the player is browsing.
        if (requestedPage < 0 && saved != null && saved.enabled()) requestedPage = tags.indexOf(saved) / PAGE_SIZE;
        int page = Math.max(0, Math.min(requestedPage, pages - 1));
        long generation = begin(player);
        int start = page * PAGE_SIZE;
        int end = Math.min(tags.size(), start + PAGE_SIZE);
        int choices = 1 + end - start + (page > 0 ? 1 : 0) + (page + 1 < pages ? 1 : 0);
        int columns = choices % 2 == 0 ? 2 : 1;
        int width = columns == 2 ? 144 : 290;
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(choice(player, generation, width, tagLabel("No tag", null, saved == null),
                CrabMessages.text("Hide your icon in TAB and keep your unlocks."),
                () -> select(player, generation, null, snapshot, page)));
        for (TagDefinition tag : tags.subList(start, end)) {
            Component icon = entry.icons().get(tag.id());
            Component label = tagLabel(tag.name(), icon, tag.equals(saved));
            Component tooltip = tag.description().isBlank() ? null : CrabMessages.text(tag.description());
            if (icon == null) {
                Component warning = CrabMessages.warning("You can equip this tag, but its icon won't appear on this server.");
                tooltip = tooltip == null ? warning : tooltip.append(Component.newline()).append(warning);
            }
            buttons.add(choice(player, generation, width, label, tooltip,
                    () -> select(player, generation, tag.id(), snapshot, page)));
        }
        if (page > 0) buttons.add(choice(player, generation, width, CrabMessages.text("Previous page"), null,
                () -> show(player, page - 1)));
        if (page + 1 < pages) buttons.add(choice(player, generation, width, CrabMessages.text("Next page"), null,
                () -> show(player, page + 1)));
        buttons.add(ActionButton.create(Component.text("Back", NamedTextColor.WHITE),
                CrabMessages.text("Back to settings"), 290, DialogAction.staticAction(ClickEvent.runCommand("/settings"))));

        List<DialogBody> body = new ArrayList<>();
        if (snapshot.ownedTags().isEmpty()) {
            body.add(DialogBody.plainMessage(CrabMessages.muted("Earn tags through events and Discord roles.")));
        } else if (tags.isEmpty() || (saved != null && !saved.enabled())) {
            body.add(DialogBody.plainMessage(CrabMessages.muted("Some tags are temporarily unavailable.")));
        }
        if (pages > 1) body.add(DialogBody.plainMessage(CrabMessages.muted("Page " + (page + 1) + " of " + pages)));
        DialogBase base = DialogBase.builder(SettingsDialog.title(player))
                .body(body).pause(false).canCloseWithEscape(true)
                .afterAction(DialogBase.DialogAfterAction.NONE).build();
        player.showDialog(Dialog.create(builder -> builder.empty().base(base)
                .type(DialogType.multiAction(buttons, done(player, generation, 290), columns))));
    }

    private static Component tagLabel(String name, Component icon, boolean selected) {
        Component label = selected ? CrabMessages.success(name) : Component.text(name, NamedTextColor.WHITE);
        return icon == null ? label : Component.empty().append(icon).append(Component.space()).append(label);
    }

    private void select(Player player, long generation, String tagId, TagSnapshot snapshot, int page) {
        if (service.isSelecting(player.getUniqueId()) || Objects.equals(tagId, snapshot.selectedTagId())) return;
        service.select(player, tagId, snapshot.revision(), response -> {
            if (!current(player, generation)) return;
            if (response.timedOut()) {
                dismiss(player);
                player.closeDialog();
                player.sendMessage(CrabMessages.warning("Your tag change is unconfirmed. Reopen /tags to check before trying again."));
                return;
            }
            switch (response.status()) {
                case OK -> {
                    ping(player);
                    show(player, page);
                }
                case STALE_STATE -> {
                    player.sendMessage(CrabMessages.warning("Your tags changed while this menu was open. Please choose again."));
                    show(player, page);
                }
                case NOT_OWNED, DISABLED, UNKNOWN_TAG -> {
                    player.sendMessage(CrabMessages.error("That tag is no longer available to select."));
                    show(player, page);
                }
                case UNAVAILABLE -> {
                    dismiss(player);
                    player.closeDialog();
                    player.sendMessage(CrabMessages.error("Your tag could not be saved. Please try /tags again."));
                }
            }
        });
    }

    public static void ping(Player player) {
        player.playSound(PING, Sound.Emitter.self());
    }

    public ActionButton done(Player player, long generation, int width) {
        return ActionButton.create(Component.text("Done", NamedTextColor.WHITE), null, width,
                click(player, generation, () -> {
                    dismiss(player);
                    player.closeDialog();
                }));
    }

    private ActionButton choice(Player player, long generation, int width, Component label, Component tooltip, Runnable callback) {
        return ActionButton.create(label, tooltip, width, click(player, generation, callback));
    }

    /** Settings and Tags share a menu lifetime so old buttons cannot replace a newer screen. */
    public DialogAction click(Player player, long generation, Runnable callback) {
        return DialogAction.customClick((view, audience) ->
                service.runOnMain(() -> {
                    if (audience == player && current(player, generation)) callback.run();
                }), ClickCallback.Options.builder().uses(1).build());
    }

    public long begin(Player player) {
        long generation = ++nextGeneration;
        generations.put(player.getUniqueId(), generation);
        return generation;
    }

    private boolean current(Player player, long generation) {
        return player.isOnline() && Objects.equals(generations.get(player.getUniqueId()), generation);
    }

    @EventHandler
    public void onCommand(PlayerCommandPreprocessEvent event) {
        // A later command may open another menu before the proxy reply arrives.
        dismiss(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        dismiss(event.getPlayer());
    }
}
