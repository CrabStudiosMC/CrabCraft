package crabcraft.net.crabUtilities.teleport;

import crabcraft.net.crabUtilities.CrabMessages;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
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

    public TeleportRequestCommand() {
        this(Bukkit::getOnlinePlayers, System::nanoTime);
    }

    TeleportRequestCommand(Supplier<Collection<? extends Player>> onlinePlayers, LongSupplier clock) {
        this.onlinePlayers = onlinePlayers;
        this.clock = clock;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(CrabMessages.error("Only players can use /" + label + "."));
            return true;
        }
        switch (command.getName()) {
            case "tpa", "tpahere" -> {
                if (!player.hasPermission(PERMISSION)) {
                    player.sendMessage(CrabMessages.error("You don't have permission to send teleport requests."));
                } else if (args.length != 1) {
                    return false;
                } else {
                    request(player, args[0], command.getName().equals("tpahere"));
                }
            }
            case "tpaccept", "tpdeny" -> {
                if (args.length > 1) return false;
                var matches = incoming(player)
                        .filter(request -> args.length == 0 || request.sender().getName().equalsIgnoreCase(args[0]))
                        .toList();
                if (matches.isEmpty()) {
                    player.sendMessage(CrabMessages.error("No matching teleport request."));
                } else if (matches.size() > 1) {
                    player.sendMessage(CrabMessages.warning("You have multiple requests. Use /" + label + " <player>."));
                } else {
                    respond(matches.getFirst(), command.getName().equals("tpaccept"));
                }
            }
            case "tpauto" -> {
                if (args.length != 0) return false;
                if (autoAccept.remove(player.getUniqueId())) {
                    player.sendMessage(CrabMessages.text("You now need to accept each /tpa request."));
                } else {
                    autoAccept.add(player.getUniqueId());
                    player.sendMessage(CrabMessages.success("New /tpa requests will be accepted automatically until you leave. "
                            + "Use /tpauto to turn this off. /tpahere still needs your approval."));
                }
            }
        }
        return true;
    }

    private void request(Player sender, String name, boolean here) {
        Player recipient = onlinePlayers.get().stream()
                .filter(player -> player.getName().equalsIgnoreCase(name))
                .filter(player -> visible(sender, player))
                .findFirst().orElse(null);
        if (recipient == null) {
            sender.sendMessage(CrabMessages.error("That player is not online."));
            return;
        }
        if (sender == recipient) {
            sender.sendMessage(CrabMessages.error("You can't send yourself a teleport request."));
            return;
        }
        if (incoming(recipient).anyMatch(request -> request.sender() == sender)) {
            sender.sendMessage(CrabMessages.error("You already have a pending request with that player."));
            return;
        }
        if (!here && autoAccept.contains(recipient.getUniqueId())) {
            teleport(sender, recipient);
            return;
        }

        Request request = new Request(sender, recipient, here, clock.getAsLong());
        pending.add(request);
        sender.sendMessage(CrabMessages.success("Teleport request sent to " + recipient.getName() + "."));
        String action = here ? " wants you to teleport to them." : " wants to teleport to you.";
        recipient.sendMessage(CrabMessages.highlight(sender.getName()).append(CrabMessages.text(action))
                .append(CrabMessages.muted(" Expires in " + LIFETIME.toSeconds() + " seconds.\n"))
                .append(CrabMessages.success("[Accept]").clickEvent(button(request, true)))
                .append(CrabMessages.error(" [Deny]").clickEvent(button(request, false))));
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
            recipient.sendMessage(CrabMessages.error("That teleport request is no longer available."));
            return;
        }
        if (!accept) {
            sender.sendMessage(CrabMessages.text(recipient.getName() + " denied your teleport request."));
            recipient.sendMessage(CrabMessages.text("Denied the teleport request from " + sender.getName() + "."));
        } else if (request.here()) {
            teleport(recipient, sender);
        } else {
            teleport(sender, recipient);
        }
    }

    private static void teleport(Player traveller, Player destination) {
        traveller.teleportAsync(destination.getLocation()).whenComplete((success, error) -> {
            if (error != null || !Boolean.TRUE.equals(success)) {
                traveller.sendMessage(CrabMessages.error("Teleport failed."));
                destination.sendMessage(CrabMessages.error("Teleport failed."));
                return;
            }
            traveller.sendMessage(CrabMessages.success("Teleported to " + destination.getName() + "."));
            destination.sendMessage(CrabMessages.success(traveller.getName() + " teleported to you."));
        });
    }

    private static boolean visible(Player first, Player second) {
        return first.canSee(second) && second.canSee(first);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!(sender instanceof Player player) || args.length != 1) return List.of();
        Stream<? extends Player> candidates = switch (command.getName()) {
            case "tpa", "tpahere" -> player.hasPermission(PERMISSION)
                    ? onlinePlayers.get().stream().filter(other -> other != player && visible(player, other))
                    : Stream.empty();
            case "tpaccept", "tpdeny" -> incoming(player).map(Request::sender);
            default -> Stream.empty();
        };
        return candidates.map(Player::getName)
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
