package crabcraft.net.crabUtilities.teleport;

import crabcraft.net.crabUtilities.NicknameComponentResolver;
import crabcraft.net.crabUtilities.chat.MentionProcessor;
import crabcraft.net.crabUtilities.config.InvitationMessages;
import crabcraft.net.crabUtilities.config.MessageTemplates;
import crabcraft.net.crabUtilities.config.ModuleConfigManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.stream.Stream;

public final class TeleportRequestCommand implements TabExecutor, Listener {

    private static final String PERMISSION = "crabutilities.tpa";
    private static final Duration LIFETIME = Duration.ofSeconds(60);
    private static final ClickCallback.Options BUTTON_OPTIONS = ClickCallback.Options.builder()
            .uses(1).lifetime(LIFETIME).build();

    private record Request(Player sender, Player recipient, boolean here, long created) {
        boolean expired(long now) {
            return now - created >= LIFETIME.toNanos();
        }
    }

    private final List<Request> pending = new ArrayList<>();
    private final Set<UUID> autoAccept = new HashSet<>();
    private final Supplier<Collection<? extends Player>> onlinePlayers;
    private final LongSupplier clock;
    private final Supplier<MessageTemplates> messages;

    public TeleportRequestCommand(Supplier<MessageTemplates> messages) {
        this(Bukkit::getOnlinePlayers, System::nanoTime, messages);
    }

    TeleportRequestCommand(Supplier<Collection<? extends Player>> onlinePlayers, LongSupplier clock) {
        this(onlinePlayers, clock, ModuleConfigManager::bundledMessages);
    }

    private TeleportRequestCommand(Supplier<Collection<? extends Player>> onlinePlayers, LongSupplier clock,
                                   Supplier<MessageTemplates> messages) {
        this.messages = messages;
        this.onlinePlayers = onlinePlayers;
        this.clock = clock;
    }

    private Component message(String key) {
        return messages.get().render("teleport." + key);
    }

    private Component message(String key, String field, String value) {
        return messages.get().render("teleport." + key, Placeholder.unparsed(field, value));
    }

    private Component message(String key, Player player) {
        return messages.get().render("teleport." + key,
                Placeholder.component("player", NicknameComponentResolver.nicknameOrName(player)));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(message("player-only", "command", label));
            return true;
        }
        switch (command.getName()) {
            case "tpa", "tpahere" -> {
                if (!player.hasPermission(PERMISSION)) {
                    player.sendMessage(message("no-permission"));
                } else if (args.length != 1) {
                    player.sendMessage(message("usage", "usage", command.getUsage()));
                } else {
                    request(player, args[0], command.getName().equals("tpahere"));
                }
            }
            case "tpaccept", "tpdeny" -> {
                if (args.length > 1) {
                    player.sendMessage(message("usage", "usage", command.getUsage()));
                    return true;
                }
                Player from = args.length == 0 ? null : findPlayer(player, args[0]);
                var matches = incoming(player)
                        .filter(request -> args.length == 0 || request.sender() == from)
                        .toList();
                if (matches.isEmpty()) {
                    player.sendMessage(message("no-match"));
                } else if (matches.size() > 1) {
                    player.sendMessage(message("choose-player", "command", label));
                } else {
                    respond(matches.getFirst(), command.getName().equals("tpaccept"));
                }
            }
            case "tpauto" -> {
                if (args.length != 0) {
                    player.sendMessage(message("usage", "usage", command.getUsage()));
                } else if (autoAccept.remove(player.getUniqueId())) {
                    player.sendMessage(message("auto-disabled"));
                } else {
                    autoAccept.add(player.getUniqueId());
                    player.sendMessage(message("auto-enabled"));
                }
            }
        }
        return true;
    }

    private List<? extends Player> visiblePlayers(Player viewer) {
        return onlinePlayers.get().stream().filter(player -> visible(viewer, player)).toList();
    }

    private Player findPlayer(Player viewer, String name) {
        var visible = visiblePlayers(viewer);
        var target = MentionProcessor.aliasIndex(visible).target(name);
        if (target == null) return null;
        return visible.stream().filter(player -> player.getUniqueId().equals(target.uuid()))
                .findFirst().orElse(null);
    }

    private void request(Player sender, String name, boolean here) {
        Player recipient = findPlayer(sender, name);
        if (recipient == null) {
            sender.sendMessage(message("offline"));
            return;
        }
        if (sender == recipient) {
            sender.sendMessage(message("self"));
            return;
        }
        if (incoming(recipient).anyMatch(request -> request.sender() == sender)) {
            sender.sendMessage(message("duplicate"));
            return;
        }
        if (!here && autoAccept.contains(recipient.getUniqueId())) {
            teleport(sender, recipient);
            return;
        }

        Request request = new Request(sender, recipient, here, clock.getAsLong());
        pending.add(request);
        sender.sendMessage(message("sent", recipient));
        recipient.sendMessage(InvitationMessages.render(messages.get(), here ? "tpahere" : "tpa",
                NicknameComponentResolver.nicknameOrName(sender), LIFETIME.toSeconds(),
                button(request, true), button(request, false)));
    }

    // Bind each button to its original request, even if the same player asks again.
    private ClickEvent<?> button(Request request, boolean accept) {
        return ClickEvent.callback(audience -> {
            if (audience == request.recipient()) respond(request, accept);
        }, BUTTON_OPTIONS);
    }

    private Stream<Request> incoming(Player recipient) {
        long now = clock.getAsLong();
        pending.removeIf(request -> request.expired(now));
        return pending.stream().filter(request -> request.recipient() == recipient)
                .filter(request -> visible(request.sender(), recipient));
    }

    private void respond(Request request, boolean accept) {
        Player sender = request.sender();
        Player recipient = request.recipient();
        if (!pending.removeIf(candidate -> candidate == request) || request.expired(clock.getAsLong())
                || !visible(sender, recipient) || !sender.hasPermission(PERMISSION)) {
            recipient.sendMessage(message("unavailable"));
            return;
        }
        if (!accept) {
            sender.sendMessage(message("declined", recipient));
            recipient.sendMessage(message("declined-by-you", sender));
        } else if (request.here()) {
            teleport(recipient, sender);
        } else {
            teleport(sender, recipient);
        }
    }

    private void teleport(Player traveller, Player destination) {
        traveller.teleportAsync(destination.getLocation()).whenComplete((success, error) -> {
            if (error != null || !Boolean.TRUE.equals(success)) {
                traveller.sendMessage(message("failed"));
                destination.sendMessage(message("failed"));
                return;
            }
            traveller.sendMessage(message("teleported", destination));
            destination.sendMessage(message("arrived", traveller));
        });
    }

    private static boolean visible(Player first, Player second) {
        return first.canSee(second) && second.canSee(first);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!(sender instanceof Player player) || args.length != 1) return List.of();
        var visible = visiblePlayers(player);
        Stream<? extends Player> candidates = switch (command.getName()) {
            case "tpa", "tpahere" -> player.hasPermission(PERMISSION)
                    ? visible.stream().filter(other -> other != player)
                    : Stream.empty();
            case "tpaccept", "tpdeny" -> incoming(player).map(Request::sender);
            default -> Stream.empty();
        };
        var names = MentionProcessor.aliasIndex(visible).completionNames();
        return candidates.map(candidate -> names.get(candidate.getUniqueId()))
                .filter(Objects::nonNull)
                .filter(name -> name.regionMatches(true, 0, args[0], 0, args[0].length()))
                .sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        autoAccept.remove(player.getUniqueId());
        pending.removeIf(request -> request.sender() == player || request.recipient() == player);
    }

    public void shutdown() {
        pending.clear();
        autoAccept.clear();
    }
}
