package crabcraft.net.crabUtilities.teleport;

import io.papermc.paper.adventure.PaperAdventure;
import io.papermc.paper.adventure.providers.ClickCallbackProviderImpl;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.minecraft.nbt.TagParser;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerQuitEvent;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public final class TeleportRequestRegressionTest {
    private final Stub first = new Stub();
    private final Stub second = new Stub();
    private final Stub recipient = new Stub();
    private long now;
    private final TeleportRequestCommand handler = new TeleportRequestCommand(
            () -> List.of(first.player, second.player, recipient.player), () -> now);

    public static void main(String[] args) throws Exception {
        new TeleportRequestRegressionTest().selectsTheRightRequestAndDirection();
        new TeleportRequestRegressionTest().buttonsOnlyRespondToTheirOriginalRequest();
        new TeleportRequestRegressionTest().autoAcceptNeverMovesTheRecipient();
        new TeleportRequestRegressionTest().invalidatesStaleRequests();
    }

    private void buttonsOnlyRespondToTheirOriginalRequest() throws Exception {
        first.allowed = true;
        run(first, "tpa", recipient.name);
        Component original = recipient.message;
        click(original, 1);
        run(first, "tpahere", recipient.name);
        Component replacement = recipient.message;
        click(original, 0);
        check(first.moves.isEmpty() && recipient.moves.isEmpty(), "stale button accepted a different request");
        click(replacement, 0);
        check(recipient.moves.equals(List.of(first.location)), "accept button failed");
    }

    private void click(Component message, int index) throws Exception {
        var payload = (ClickEvent.Payload.Custom) message.children().stream()
                .map(Component::clickEvent).filter(event -> event != null).toList().get(index).payload();
        var callbacks = ClickCallbackProviderImpl.ADVENTURE_CLICK_MANAGER;
        callbacks.handleQueue(1);
        callbacks.tryRunCallback(recipient.player, PaperAdventure.asVanilla(payload.key()),
                Optional.of(TagParser.parseCompoundFully(payload.nbt().string())));
    }

    private void selectsTheRightRequestAndDirection() {
        first.allowed = second.allowed = true;
        run(first, "tpa", recipient.name);
        run(second, "tpahere", recipient.name);
        run(recipient, "tpaccept");
        check(first.moves.isEmpty() && recipient.moves.isEmpty(), "ambiguous acceptance moved someone");
        run(recipient, "tpaccept", second.name);
        check(recipient.moves.equals(List.of(second.location)), "tpahere moved the wrong player");
        run(recipient, "tpaccept");
        check(first.moves.equals(List.of(recipient.location)), "tpa did not move the sender");
        run(first, "tpahere", recipient.name);
        run(recipient, "tpdeny");
        run(recipient, "tpaccept");
        check(recipient.moves.size() == 1, "denied request was accepted");
    }

    private void autoAcceptNeverMovesTheRecipient() {
        run(recipient, "tpauto");
        run(first, "tpa", recipient.name);
        check(first.moves.isEmpty(), "auto-accept bypassed send permission");
        first.allowed = true;
        run(first, "tpa", recipient.name);
        check(first.moves.equals(List.of(recipient.location)), "auto-accept did not move the sender");
        run(first, "tpahere", recipient.name);
        check(recipient.moves.isEmpty(), "auto-accept moved the recipient");
        run(recipient, "tpaccept");
        check(recipient.moves.equals(List.of(first.location)), "manual approval failed with tpauto enabled");
        run(recipient, "tpauto");
        run(first, "tpa", recipient.name);
        check(first.moves.size() == 1, "tpauto did not toggle off");
        run(recipient, "tpauto");
        quit(recipient);
        run(recipient, "tpaccept");
        run(first, "tpa", recipient.name);
        check(first.moves.size() == 1, "request or auto-accept survived a disconnect");
    }

    private void invalidatesStaleRequests() {
        first.allowed = true;
        run(first, "tpa", recipient.name);
        first.allowed = false;
        run(recipient, "tpaccept");
        first.allowed = true;
        run(first, "tpa", recipient.name);
        now += Duration.ofSeconds(60).toNanos();
        run(recipient, "tpaccept");
        run(first, "tpa", recipient.name);
        quit(first);
        run(recipient, "tpaccept");
        run(first, "tpa", recipient.name);
        first.visible = false;
        run(recipient, "tpaccept");
        check(first.moves.isEmpty(), "stale or hidden request was accepted");
    }

    private void run(Stub sender, String label, String... args) {
        Command command = new Command(label) {
            @Override
            public boolean execute(CommandSender sender, String label, String[] args) {
                throw new UnsupportedOperationException();
            }
        };
        check(handler.onCommand(sender.player, command, label, args), "unexpected usage for " + label);
    }

    private void quit(Stub stub) {
        handler.onQuit(new PlayerQuitEvent(stub.player, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));
    }

    private static final class Stub {
        final UUID id = UUID.randomUUID();
        final String name = "Test_" + id.toString().substring(0, 8);
        final Location location = new Location(null, Math.random(), Math.random(), Math.random());
        final List<Location> moves = new ArrayList<>();
        boolean allowed;
        boolean visible = true;
        Component message;
        final Player player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(),
                new Class<?>[] { Player.class }, (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> name;
                    case "getUniqueId" -> id;
                    case "getLocation" -> location;
                    case "canSee" -> visible;
                    case "hasPermission" -> allowed && "crabutilities.tpa".equals(args[0]);
                    case "sendMessage" -> {
                        message = (Component) args[0];
                        yield null;
                    }
                    case "teleportAsync" -> {
                        moves.add((Location) args[0]);
                        yield CompletableFuture.completedFuture(true);
                    }
                    case "equals" -> proxy == args[0];
                    default -> throw new AssertionError(method.getName());
                });
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
