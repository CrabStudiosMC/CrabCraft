package crabcraft.net.crabUtilities.afk;

import crabcraft.net.crabUtilities.PaperVanishManager;
import crabcraft.net.crabUtilities.chat.bridge.PaperChatBridge;
import crabcraft.net.crabUtilities.config.MessageTemplates;
import crabcraft.net.crabUtilities.chatbridge.ChatBridgeProtocol;
import crabcraft.net.crabUtilities.vanish.VanishBridgeProtocol;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.craftbukkit.persistence.CraftPersistentDataContainer;
import org.bukkit.craftbukkit.persistence.CraftPersistentDataTypeRegistry;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

final class AfkRegressionTest {

    private static final UUID PLAYER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final long FIVE_MINUTES = Duration.ofMinutes(5).toNanos();

    public static void main(String[] args) throws ReflectiveOperationException {
        AfkTracker tracker = new AfkTracker(FIVE_MINUTES);
        tracker.add(PLAYER, 0L);
        check(!tracker.markIdle(PLAYER, FIVE_MINUTES - 1L), "AFK began before five idle minutes");
        check(tracker.markIdle(PLAYER, FIVE_MINUTES), "AFK did not begin after five idle minutes");
        check(tracker.isAfk(PLAYER), "the placeholder state did not reflect automatic AFK");
        check(!tracker.markIdle(PLAYER, FIVE_MINUTES + 1L), "idle polling repeated the AFK transition");
        check(tracker.recordActivity(PLAYER, FIVE_MINUTES + 2L), "activity did not clear automatic AFK");
        check(!tracker.isAfk(PLAYER), "AFK stayed set after activity");
        check(!tracker.recordActivity(PLAYER, FIVE_MINUTES + 3L), "ordinary activity reported an AFK transition");
        check(!tracker.markIdle(PLAYER, 2L * FIVE_MINUTES), "activity did not restart the idle timeout");

        check(tracker.toggle(PLAYER, 2L * FIVE_MINUTES), "manual /afk did not enable AFK");
        check(!tracker.toggle(PLAYER, 2L * FIVE_MINUTES + 1L), "/afk did not toggle AFK off");
        check(!tracker.markIdle(PLAYER, 3L * FIVE_MINUTES), "leaving manual AFK immediately marked AFK again");
        check(tracker.toggle(PLAYER, 3L * FIVE_MINUTES), "manual AFK could not be re-enabled");
        check(tracker.recordActivity(PLAYER, 3L * FIVE_MINUTES + 1L), "movement did not clear manual AFK");

        tracker.toggle(PLAYER, 4L * FIVE_MINUTES);
        tracker.remove(PLAYER);
        check(!tracker.isAfk(PLAYER), "disconnected players stayed AFK");
        check(!tracker.recordActivity(PLAYER, 4L * FIVE_MINUTES), "movement resurrected disconnected state");
        tracker.add(PLAYER, 4L * FIVE_MINUTES);
        check(!tracker.isAfk(PLAYER), "rejoining restored old AFK state");
        tracker.clear();
        check(!tracker.isAfk(PLAYER), "shutdown retained AFK state");

        checkAfkTransitions();
    }

    private static void checkAfkTransitions() throws ReflectiveOperationException {
        var serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        Object previousServer = serverField.get(null);
        try {
            BridgeFixture blocked = new BridgeFixture();
            blocked.markAfk(false);
            String reply = "/r " + UUID.randomUUID();
            blocked.bridge.onPluginMessageReceived(ChatBridgeProtocol.CHANNEL, blocked.player,
                    ChatBridgeProtocol.muteState(PLAYER, UUID.randomUUID().toString(), null));
            check(blocked.command(reply, false).isCancelled() && blocked.sent == 0
                    && blocked.manager.isAfk(PLAYER), "muted reply counted as activity");
            blocked.setVanished(true);
            check(blocked.command(reply, false).isCancelled() && blocked.sent == 0,
                    "vanish allowed a muted player to reply");
            check(blocked.command("/sc " + UUID.randomUUID(), false).isCancelled() && blocked.sent == 0,
                    "vanish allowed a muted player to send staff chat");

            BridgeFixture status = new BridgeFixture();
            status.tracker.add(PLAYER, System.nanoTime());
            status.manager.onCommand(status.player, null, "afk", new String[0]);
            check(status.manager.isAfk(PLAYER), "/afk did not enable AFK");
            status.manager.onCommand(status.player, null, "afk", new String[0]);
            check(!status.manager.isAfk(PLAYER), "/afk did not disable AFK");
            status.tracker.add(PLAYER, System.nanoTime() - FIVE_MINUTES);
            var checkIdle = AfkManager.class.getDeclaredMethod("checkIdle");
            checkIdle.setAccessible(true);
            checkIdle.invoke(status.manager);
            checkIdle.invoke(status.manager);
            check(status.manager.isAfk(PLAYER), "idle polling did not enable AFK");
            World world = proxy(World.class, (object, method, args) ->
                    method.getName().equals("equals") && object == args[0]);
            Location from = new Location(world, 0, 0, 0);
            status.manager.onMove(new PlayerMoveEvent(status.player, from, from.clone()));
            check(status.manager.isAfk(PLAYER), "unchanged position and orientation cleared AFK");
            status.manager.onMove(new PlayerMoveEvent(status.player, from, from.clone().add(1, 0, 0)));
            check(!status.manager.isAfk(PLAYER), "movement did not clear automatic AFK");
            status.manager.onCommand(status.player, null, "afk", new String[0]);
            Location turned = from.clone();
            turned.setYaw(90);
            status.manager.onMove(new PlayerMoveEvent(status.player, from, turned));
            check(!status.manager.isAfk(PLAYER), "looking around did not clear manual AFK");
            check(status.messages.equals(List.of("You are now AFK.", "You are no longer AFK.",
                    "You are now AFK.", "You are no longer AFK.", "You are now AFK.", "You are no longer AFK.")),
                    "expected one private message per AFK change");

            for (boolean manual : List.of(false, true)) {
                for (String command : List.of("/msg Alex hello", "/r hello", "/sc hello")) {
                    BridgeFixture fixture = new BridgeFixture();
                    fixture.markAfk(manual);
                    PlayerCommandPreprocessEvent event = fixture.command(command, false);
                    check(event.isCancelled(), command + " was not intercepted by the bridge");
                    check(fixture.sent == 1,
                            command + " was not sent exactly once");
                    fixture.checkStillAfk(command);
                }

                BridgeFixture fixture = new BridgeFixture();
                fixture.markAfk(manual);
                fixture.primaryThread = false;
                AsyncChatEvent event = fixture.chat("# " + UUID.randomUUID(), false);
                check(!event.isCancelled(), "a leading # still selected staff chat");
                fixture.checkNoActivity();
                fixture.checkStillAfk("public chat");
            }

            checkVanishedChat();

            BridgeFixture rejected = new BridgeFixture();
            rejected.markAfk(true);
            rejected.command("/msg Alex", false);
            rejected.command("/r", false);
            rejected.command("/sc", false);
            rejected.command("/msg Alex already cancelled", true);
            rejected.command("/r already cancelled", true);
            rejected.command("/sc already cancelled", true);
            rejected.chat("# " + UUID.randomUUID(), true);
            rejected.staffPermission = false;
            rejected.command("/sc denied", false);
            rejected.chat("# " + UUID.randomUUID(), false);
            rejected.staffPermission = true;
            String oversized = "x".repeat(28_001);
            rejected.command("/msg Alex " + oversized, false);
            rejected.command("/r " + oversized, false);
            rejected.command("/sc " + oversized, false);
            rejected.chat("# " + oversized, false);
            rejected.online = false;
            rejected.command("/msg Alex disconnected", false);
            rejected.checkNoActivity();

            BridgeFixture disconnecting = new BridgeFixture();
            disconnecting.markAfk(false);
            disconnecting.primaryThread = false;
            disconnecting.command("/sc " + UUID.randomUUID(), false);
            disconnecting.online = false;
            disconnecting.primaryThread = true;
            disconnecting.tasks.remove().run();
            disconnecting.checkNoActivity();
        } finally {
            serverField.set(null, previousServer);
        }
    }

    private static void checkVanishedChat() throws ReflectiveOperationException {
        BridgeFixture fixture = new BridgeFixture();
        fixture.markAfk(false);
        fixture.setVanished(true);
        String text = UUID.randomUUID().toString();
        String target = UUID.randomUUID().toString().substring(0, 12);
        for (String input : List.of(text, "# " + text, "/minecraft:tell " + target + " " + text, "/say " + text)) {
            boolean cancelled = input.startsWith("/")
                    ? fixture.command(input, false).isCancelled() : fixture.chat(input, false).isCancelled();
            check(cancelled && fixture.messages.equals(List.of(fixture.warning)),
                    "vanished chat was not blocked with a single warning");
            fixture.messages.clear();
            fixture.checkNoActivity();
        }
        check(!fixture.command("/vanish off", false).isCancelled(), "unrelated commands were blocked");
        for (String label : List.of("/sc ", "/staffchat ")) {
            check(fixture.command(label + text, false).isCancelled(), "staff command escaped the bridge");
        }
        check(fixture.sent == 2 && fixture.messages.isEmpty(), "staff chat was blocked while vanished");
        fixture.staffPermission = false;
        fixture.command("/sc " + text, false);
        check(fixture.sent == 2 && fixture.messages.size() == 1, "vanish granted staff chat permission");
        fixture.messages.clear();
        fixture.staffPermission = true;
        for (String input : List.of("/msg " + target + " " + text, "/r " + text)) {
            check(fixture.command(input, false).isCancelled(), "private command escaped the bridge");
        }
        check(fixture.sent == 4 && fixture.messages.isEmpty(), "vanished private messages did not reach Velocity");
        fixture.setVanished(false);
        check(!fixture.chat(text, false).isCancelled(), "public chat stayed blocked after unvanish");
        fixture.command("/r " + text, false);
        check(fixture.sent == 5 && fixture.messages.isEmpty(), "private replies stayed blocked after unvanish");
    }

    /** Applies Bukkit's cancellation rule when invoking the actual listener methods. */
    private static void dispatch(Object listener, String methodName, Event event)
            throws ReflectiveOperationException {
        var method = listener.getClass().getMethod(methodName, event.getClass());
        EventHandler handler = method.getAnnotation(EventHandler.class);
        if (handler.ignoreCancelled() && event instanceof Cancellable cancellable
                && cancellable.isCancelled()) return;
        method.invoke(listener, event);
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }

    private static final class BridgeFixture {
        final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
        final AfkManager manager;
        final AfkTracker tracker;
        final PaperChatBridge bridge;
        final PaperVanishManager vanish;
        long revision;
        final String warning = UUID.randomUUID().toString();
        final Player player;
        boolean primaryThread = true;
        boolean staffPermission = true;
        boolean online = true;
        int sent;
        final List<String> messages = new ArrayList<>();

        BridgeFixture() throws ReflectiveOperationException {
            var data = new CraftPersistentDataContainer(new CraftPersistentDataTypeRegistry());
            player = proxy(Player.class, (object, method, args) -> switch (method.getName()) {
                case "equals" -> object == args[0];
                case "getUniqueId" -> PLAYER;
                case "getNearbyEntities" -> List.of();
                case "getPersistentDataContainer" -> data;
                case "isSilent", "isSleepingIgnored" -> false;
                case "isCollidable", "getAffectsSpawning" -> true;
                case "hasPermission" -> staffPermission;
                case "isOnline" -> online;
                case "sendMessage" -> {
                    messages.add(PlainTextComponentSerializer.plainText().serialize((Component) args[0]));
                    yield null;
                }
                case "sendPluginMessage" -> {
                    check(primaryThread, "bridge payload was sent off the main thread");
                    if (ChatBridgeProtocol.CHANNEL.equals(args[1])) sent++;
                    yield null;
                }
                default -> null;
            });
            BukkitScheduler scheduler = proxy(BukkitScheduler.class, (object, method, args) -> {
                if (method.getName().equals("runTask")) tasks.add((Runnable) args[1]);
                return null;
            });
            ConsoleCommandSender console = proxy(ConsoleCommandSender.class, (object, method, args) -> {
                if (method.getName().equals("sendMessage")) throw new AssertionError("AFK announced to console");
                return null;
            });
            Server server = proxy(Server.class, (object, method, args) -> switch (method.getName()) {
                case "isPrimaryThread" -> primaryThread;
                case "getScheduler" -> scheduler;
                case "getOnlinePlayers" -> List.of(player);
                case "getConsoleSender" -> console;
                default -> null;
            });
            var serverField = Bukkit.class.getDeclaredField("server");
            serverField.setAccessible(true);
            serverField.set(null, server);
            Plugin plugin = proxy(Plugin.class, (object, method, args) ->
                    method.getName().equals("getServer") ? server : null);
            manager = new AfkManager(plugin);
            var trackerField = AfkManager.class.getDeclaredField("tracker");
            trackerField.setAccessible(true);
            tracker = (AfkTracker) trackerField.get(manager);
            vanish = new PaperVanishManager(plugin, player -> {});
            setVanished(false);
            bridge = new PaperChatBridge(plugin, () -> new MessageTemplates(java.util.Map.of(
                    "vanish.chat-blocked", warning,
                    "punishments.mute-reminder.permanent", "Muted: <reason>",
                    "punishments.appeal", "Appeal")), vanish);
            check(!bridge.canSpeak(PLAYER), "voice allowed before mute synchronisation");
            bridge.onPluginMessageReceived(ChatBridgeProtocol.CHANNEL, player,
                    ChatBridgeProtocol.muteState(PLAYER, null, null));
        }

        void setVanished(boolean enabled) {
            vanish.onPluginMessageReceived(VanishBridgeProtocol.CHANNEL, player,
                    VanishBridgeProtocol.status(++revision, enabled));
        }

        void markAfk(boolean manual) {
            long beforeSend = System.nanoTime();
            tracker.add(PLAYER, beforeSend - FIVE_MINUTES);
            if (manual) {
                tracker.toggle(PLAYER, beforeSend - FIVE_MINUTES);
            } else {
                check(tracker.markIdle(PLAYER, beforeSend), "fixture did not enter automatic AFK");
            }
        }

        PlayerCommandPreprocessEvent command(String message, boolean cancelled)
                throws ReflectiveOperationException {
            PlayerCommandPreprocessEvent event = new PlayerCommandPreprocessEvent(player, message, Set.of());
            event.setCancelled(cancelled);
            dispatch(bridge, "onCommand", event);
            return event;
        }

        AsyncChatEvent chat(String message, boolean cancelled) throws ReflectiveOperationException {
            Component component = Component.text(message);
            AsyncChatEvent event = new AsyncChatEvent(!primaryThread, player, Set.of(),
                    (source, displayName, content, viewer) -> content, component, component, null);
            event.setCancelled(cancelled);
            dispatch(bridge, "onChat", event);
            return event;
        }

        void checkStillAfk(String label) {
            check(manager.isAfk(PLAYER), label + " cleared AFK");
            check(messages.isEmpty(), label + " sent an AFK announcement");
        }

        void checkNoActivity() {
            check(sent == 0 && tasks.isEmpty(),
                    "rejected or disconnected bridge communication was sent");
            check(manager.isAfk(PLAYER), "rejected bridge communication cleared AFK");
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
