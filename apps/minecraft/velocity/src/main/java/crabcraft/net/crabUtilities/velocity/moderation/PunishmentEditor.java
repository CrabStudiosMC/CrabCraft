package crabcraft.net.crabUtilities.velocity.moderation;

import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import crabcraft.net.crabUtilities.config.MessageTemplates;
import crabcraft.net.crabUtilities.moderation.ModerationMessages;
import crabcraft.net.crabUtilities.moderation.PunishmentEdit;
import crabcraft.net.crabUtilities.velocity.CrabUtilitiesVelocity;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import static crabcraft.net.crabUtilities.velocity.moderation.PunishmentMessages.date;

public final class PunishmentEditor {
    private static final MinecraftChannelIdentifier CHANNEL =
            MinecraftChannelIdentifier.from(PunishmentEdit.CHANNEL);
    private record Pending(UUID token, ServerConnection server, Instant deadline, Consumer<PunishmentEdit.Save> submit) {}

    private final CrabUtilitiesVelocity plugin;
    private final Map<Player, Pending> pending = new ConcurrentHashMap<>();

    public PunishmentEditor(CrabUtilitiesVelocity plugin) {
        this.plugin = plugin;
    }

    public void start() {
        plugin.getServer().getChannelRegistrar().register(CHANNEL);
        plugin.getServer().getEventManager().register(plugin, this);
    }

    public void shutdown() {
        plugin.getServer().getEventManager().unregisterListener(plugin, this);
        plugin.getServer().getChannelRegistrar().unregister(CHANNEL);
        clear();
    }

    public void clear() {
        pending.clear();
    }

    public void open(Player player, Punishment p) {
        if (p.reason().length() > PunishmentEdit.MAX_REASON) {
            player.sendMessage(messages().render("punishments.feedback.editor-unavailable"));
            return;
        }
        String remaining = null;
        if (p.active() && (p.type().equals("ban") || p.type().equals("mute"))) {
            remaining = p.expiresAt() == null ? messages().get("punishments.status.permanent")
                    : ModerationMessages.duration(p.expiresAt() - Instant.now().getEpochSecond());
        }
        var request = new PunishmentEdit.Open(UUID.randomUUID(), p.id(), p.player(), type(p), p.reason(), remaining, null);
        send(player, request, save -> {
            if ("save".equals(save.action())) plugin.getModeration().saveEdit(player, p, save.reason(), save.duration());
        });
    }

    void openHistory(Player player, UUID uuid, String name, int page, boolean hasNext, List<Punishment> entries) {
        boolean canEdit = player.hasPermission("crabutilities.editpunishment");
        var rows = entries.stream().map(p -> {
            String statusKey = p.removedAt() != null ? "undone" : p.type().equals("kick") ? "completed"
                    : p.active() ? "active" : "expired";
            String status = messages().get("punishments.status." + statusKey);
            String expiry = p.expiresAt() != null ? date(p.expiresAt())
                    : p.type().equals("ban") || p.type().equals("mute") ? messages().get("punishments.status.permanent") : null;
            return new PunishmentEdit.Entry(p.id(), type(p), status, p.reason(), p.staff(), date(p.createdAt()),
                    expiry, p.removedBy(), p.removedAt() == null ? null : date(p.removedAt()), p.removalReason(),
                    canEdit && p.removedAt() == null && p.reason().length() <= PunishmentEdit.MAX_REASON,
                    ModerationService.canUndo(player, p));
        }).toList();
        var history = new PunishmentEdit.History(page, hasNext, rows);
        var request = new PunishmentEdit.Open(UUID.randomUUID(), 0, name, null, null, null, history);
        send(player, request, choice -> plugin.getModeration().historyAction(player, uuid, name, page, hasNext, entries, choice));
    }

    private MessageTemplates messages() {
        return plugin.getConfig().messages();
    }

    private String type(Punishment p) {
        String type = messages().get("punishments.types." + PunishmentMessages.kind(p));
        if (p.banUuids().size() <= 1) return type;
        return messages().get("punishments.types.group")
                .replace("<count>", Integer.toString(p.banUuids().size())).replace("<type>", type);
    }

    private void send(Player player, PunishmentEdit.Open request, Consumer<PunishmentEdit.Save> submit) {
        ServerConnection server = player.getCurrentServer().orElse(null);
        byte[] data = PunishmentEdit.encode(request);
        if (server == null || data.length > PunishmentEdit.MAX_OPEN_BYTES) {
            player.sendMessage(messages().render("punishments.feedback.dialog-unavailable"));
            return;
        }
        var edit = new Pending(request.token(), server, Instant.now().plus(PunishmentEdit.LIFETIME), submit);
        pending.put(player, edit);
        if (!player.isActive() || !server.sendPluginMessage(CHANNEL, data)) {
            pending.remove(player, edit);
            player.sendMessage(messages().render("punishments.feedback.dialog-failed"));
        }
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        pending.remove(event.getPlayer());
    }

    @Subscribe(order = PostOrder.EARLY)
    public void onMessage(PluginMessageEvent event) {
        if (!CHANNEL.equals(event.getIdentifier())) return;
        event.setResult(PluginMessageEvent.ForwardResult.handled());
        if (!(event.getSource() instanceof ServerConnection server)
                || !(event.getTarget() instanceof Player player)
                || server.getPlayer() != player || player.getCurrentServer().orElse(null) != server) return;

        // Only the latest dialogue on this connection can act on its proxy-held snapshot.
        Pending edit = pending.get(player);
        var save = PunishmentEdit.decode(event.getData(), PunishmentEdit.Save.class);
        if (edit == null || edit.server() != server || save == null || !edit.token().equals(save.token())
                || !pending.remove(player, edit) || Instant.now().isAfter(edit.deadline())) {
            player.sendMessage(messages().render("punishments.feedback.dialog-expired"));
            return;
        }
        if (save.action() == null || save.reason() == null || save.reason().length() > PunishmentEdit.MAX_REASON
                || save.duration() == null || save.duration().length() > PunishmentEdit.MAX_DURATION) return;
        edit.submit().accept(save);
    }
}
