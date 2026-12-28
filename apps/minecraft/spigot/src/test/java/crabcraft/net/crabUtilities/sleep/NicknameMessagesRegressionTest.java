package crabcraft.net.crabUtilities.sleep;

import crabcraft.net.crabUtilities.NicknameComponentResolver;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ComponentIteratorType;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.world.ClockTimeSkipEvent;
import org.bukkit.event.world.ClockTimeSkipEvent.SkipReason;
import org.bukkit.event.world.TimeSkipEvent;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.function.Function;

final class NicknameMessagesRegressionTest {

    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    public static void main(String[] args) throws ReflectiveOperationException {
        sleepSkipsRespectClockScope();
        Component crabby = NicknameComponentResolver.fromRawNick("&#12AB34Crabby");
        check(crabby != null, "legacy hex nickname was not parsed");
        check(plain(NicknameComponentResolver.fromRawNick("&aCrabby")).equals("Crabby"),
                "legacy colour nickname was not parsed");

        Component standard = NicknameComponentResolver.fromRawNick(
                "<red><bold>Crabby</bold></red>");
        check(plain(standard).equals("Crabby"),
                "standard colour or decoration tags were not parsed");
        String standardJson = GsonComponentSerializer.gson().serialize(standard).toLowerCase();
        check(standardJson.contains("red") && standardJson.contains("bold"),
                "standard nickname styling was discarded");
        check(plain(NicknameComponentResolver.fromRawNick("<color:red>Crabby</color>"))
                        .equals("Crabby"),
                "explicit color tag was not parsed");
        check(plain(NicknameComponentResolver.fromRawNick(
                        "<gradient:#ff0000:#0000ff>Crabby</gradient>"))
                        .equals("Crabby"),
                "gradient nickname was not parsed");
        check(plain(NicknameComponentResolver.fromRawNick("<rainbow>Crabby</rainbow>"))
                        .equals("Crabby"),
                "rainbow nickname was not parsed");
        check(plain(NicknameComponentResolver.fromRawNick("<red>Crab<reset>by"))
                        .equals("Crabby"),
                "reset nickname tag was not parsed");

        for (String unsafe : List.of(
                "<click:run_command:'/op @s'>Crabby</click>",
                "<hover:show_text:'hello'>Crabby</hover>",
                "<insert:test>Crabby</insert>",
                "<newline>Crabby")) {
            Component parsed = NicknameComponentResolver.fromRawNick(unsafe);
            check(plain(parsed).equals(unsafe), "unsafe nickname tag was enabled: " + unsafe);
            checkNoInteractiveEvents(parsed, unsafe);
        }
        String malformed = "<gradient:not-a-colour>Crabby</gradient>";
        check(plain(NicknameComponentResolver.fromRawNick(malformed)).equals(malformed),
                "malformed MiniMessage nickname did not fall back to literal text");

        Component single = SleepBroadcastListener.formatMessage(
                "<player> slept.", List.of(crabby));
        check(plain(single).equals("Crabby slept."), "single sleeper did not use the nickname");
        check(GsonComponentSerializer.gson().serialize(single).toLowerCase().contains("#12ab34"),
                "single sleeper lost nickname colour");

        Component two = SleepBroadcastListener.formatMessage(
                "<players> slept (<count>).", List.of(crabby, Component.text("Shelly")));
        check(plain(two).equals("Crabby and Shelly slept (2)."),
                "two-player nickname list was not joined naturally");
        check(SleepBroadcastListener.joinNames(List.of(crabby, Component.text("Shelly"))).color() == null,
                "first nickname colour leaked into the rest of the sleeper list");

        Component three = SleepBroadcastListener.formatMessage(
                "<players>", List.of(crabby, Component.text("Shelly"), Component.text("Claws")));
        check(plain(three).equals("Crabby, Shelly, and Claws"),
                "three-player nickname list was not joined naturally");

        Component literalTags = SleepBroadcastListener.formatMessage(
                "<player> slept.", List.of(Component.text("<red>Crab</red>")));
        check(plain(literalTags).equals("<red>Crab</red> slept."),
                "nickname text was parsed as MiniMessage");

        check(NicknameComponentResolver.fromRawNick(null) == null,
                "missing nickname did not preserve the account-name fallback");
    }

    private static void sleepSkipsRespectClockScope() throws ReflectiveOperationException {
        var listener = new SleepBroadcastListener(null);
        Class<?> type;
        try {
            type = ClockTimeSkipEvent.class.getMethod("getClock").getReturnType();
        } catch (NoSuchMethodException legacy) {
            Player sleeper = proxy(Player.class, method -> true);
            World world = world(null, sleeper);
            var skip = TimeSkipEvent.class.getConstructor(World.class, SkipReason.class, long.class)
                    .newInstance(world, SkipReason.NIGHT_SKIP, 1000L);
            check(listener.sleepersToAnnounce(skip, List.of(world), 1).equals(List.of(sleeper)),
                    "26.3 world skip lost its sleeper");
            return;
        }
        var localEvent = TimeSkipEvent.class.getConstructor(World.class, type, SkipReason.class, long.class);
        var sharedEvent = ClockTimeSkipEvent.class.getConstructor(type, SkipReason.class, long.class);
        Object overworld = proxy(type, method -> null);
        Object other = proxy(type, method -> null);
        Player first = proxy(Player.class, method -> true);
        Player second = proxy(Player.class, method -> true);
        Player awake = proxy(Player.class, method -> false);
        Player unrelated = proxy(Player.class, method -> true);
        World local = world(overworld, first, awake);
        World sibling = world(overworld, second);
        List<World> worlds = List.of(local, sibling, world(other, unrelated), world(null, unrelated));

        var localSkip = localEvent.newInstance(local, overworld, SkipReason.NIGHT_SKIP, 1000);
        check(listener.sleepersToAnnounce(localSkip, worlds, 1).equals(List.of(first)),
                "a local night skip included sleepers from another world");
        var siblingSkip = localEvent.newInstance(sibling, overworld, SkipReason.NIGHT_SKIP, 1000);
        check(listener.sleepersToAnnounce(siblingSkip, worlds, 1).equals(List.of(second)),
                "independent worlds sharing a clock type suppressed each other");

        var shared = sharedEvent.newInstance(overworld, SkipReason.NIGHT_SKIP, 1000);
        shared.setCancelled(true);
        check(listener.sleepersToAnnounce(shared, worlds, 2).isEmpty(), "a cancelled skip was announced");
        shared.setCancelled(false);
        for (SkipReason reason : List.of(SkipReason.COMMAND, SkipReason.CUSTOM)) {
            var manual = sharedEvent.newInstance(overworld, reason, 1000);
            check(listener.sleepersToAnnounce(manual, worlds, 2).isEmpty(), "a manual time skip was announced");
        }
        check(listener.sleepersToAnnounce(shared, worlds, 2).equals(List.of(first, second)),
                "a shared clock skip did not include exactly its sleeping players");
        check(listener.sleepersToAnnounce(shared, worlds, 2).isEmpty(),
                "the same shared clock announced two skips in one tick");
        var otherSkip = sharedEvent.newInstance(other, SkipReason.NIGHT_SKIP, 1000);
        check(listener.sleepersToAnnounce(otherSkip, worlds, 2).equals(List.of(unrelated)),
                "one shared clock suppressed a different clock");
        check(listener.sleepersToAnnounce(shared, worlds, 3).equals(List.of(first, second)),
                "a shared clock suppressed a subsequent night skip");
    }

    private static World world(Object clock, Player... players) {
        return proxy(World.class, method -> switch (method) {
            case "getDefaultClock" -> clock;
            case "getPlayers" -> List.of(players);
            default -> throw new AssertionError(method);
        });
    }

    private static <T> T proxy(Class<T> type, Function<String, Object> handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> handler.apply(method.getName());
                }));
    }

    private static String plain(Component component) {
        return PLAIN.serialize(component);
    }

    private static void checkNoInteractiveEvents(Component component, String raw) {
        for (Component child : component.iterable(ComponentIteratorType.DEPTH_FIRST)) {
            check(child.clickEvent() == null && child.hoverEvent() == null && child.insertion() == null,
                    "unsafe nickname event was attached: " + raw);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
