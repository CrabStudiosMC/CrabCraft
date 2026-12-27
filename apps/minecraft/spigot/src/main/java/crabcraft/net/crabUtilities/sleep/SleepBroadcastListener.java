package crabcraft.net.crabUtilities.sleep;

import crabcraft.net.crabUtilities.CrabUtilities;
import crabcraft.net.crabUtilities.CrabMessages;
import crabcraft.net.crabUtilities.NicknameComponentResolver;
import crabcraft.net.crabUtilities.PlayerVisibility;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ClockTimeSkipEvent;
import org.bukkit.event.world.TimeSkipEvent;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Announces in chat which player(s) slept to skip the night.
 *
 * <p>Opt-in and disabled by default; the config is read live on every event so
 * {@code /crabutilities reload} takes effect without re-registration.
 *
 * <p>Paper 26.4.1 fires {@link TimeSkipEvent} for a single world or its parent
 * {@link ClockTimeSkipEvent} for a shared clock. Both use the same handler list.
 * The event fires before players wake up, so we can collect sleepers from the
 * affected world or worlds while {@link Player#isSleeping()} is still true.
 *
 * <p>Player names fill MiniMessage component placeholders so styled nicknames
 * are preserved without parsing nickname text as MiniMessage tags.
 */
public class SleepBroadcastListener implements Listener {

    // Uses the shared pastel highlight and off-white body colours.
    private static final String DEFAULT_SINGLE_FORMAT =
            CrabMessages.HIGHLIGHT_TAG + "<player>"
                    + CrabMessages.TEXT_TAG + " slept to skip the night.";
    private static final String DEFAULT_MULTIPLE_FORMAT =
            CrabMessages.HIGHLIGHT_TAG + "<players>"
                    + CrabMessages.TEXT_TAG + " slept to skip the night.";
    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();

    // Some forks use a different return type for getSkipReason. Resolve it by name on the
    // shared parent so the same method works for both kinds of time skip.
    private static final Method GET_SKIP_REASON = getter(ClockTimeSkipEvent.class, "getSkipReason");
    // Paper 26.3 has ClockTimeSkipEvent but no WorldClock API or shared clock identifier.
    private static final Method GET_CLOCK = getter(ClockTimeSkipEvent.class, "getClock");
    private static final Method GET_DEFAULT_CLOCK = getter(World.class, "getDefaultClock");

    private final CrabUtilities plugin;
    private final Map<Object, Integer> lastSharedSkip = new HashMap<>();

    public SleepBroadcastListener(CrabUtilities plugin) {
        this.plugin = plugin;
    }

    private static Method getter(Class<?> type, String name) {
        try {
            return type.getMethod(name);
        } catch (NoSuchMethodException | LinkageError e) {
            return null;
        }
    }

    private static Object read(Method getter, Object owner) {
        if (getter == null) return null;
        try {
            return getter.invoke(owner);
        } catch (ReflectiveOperationException | LinkageError e) {
            return null;
        }
    }

    private static boolean isKnownNotNightSkip(ClockTimeSkipEvent event) {
        Object reason = read(GET_SKIP_REASON, event);
        return reason != null && !"NIGHT_SKIP".equals(String.valueOf(reason));
    }

    List<Player> sleepersToAnnounce(ClockTimeSkipEvent event, List<World> worlds, int tick) {
        if (event.isCancelled() || isKnownNotNightSkip(event)) {
            return List.of();
        }
        if (event instanceof TimeSkipEvent local) {
            return local.getWorld().getPlayers().stream().filter(Player::isSleeping).toList();
        }

        // Several worlds can reach their sleep threshold on the same shared clock in one tick.
        Object clock = read(GET_CLOCK, event);
        if (clock == null) return List.of();
        if (Objects.equals(lastSharedSkip.get(clock), tick)) {
            return List.of();
        }
        List<Player> sleepers = worlds.stream()
                .filter(world -> clock.equals(read(GET_DEFAULT_CLOCK, world)))
                .flatMap(world -> world.getPlayers().stream())
                .filter(Player::isSleeping)
                .toList();
        if (!sleepers.isEmpty()) {
            lastSharedSkip.put(clock, tick);
        }
        return sleepers;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTimeSkip(ClockTimeSkipEvent event) {
        if (!plugin.getConfig().getBoolean("tweaks.sleep-broadcast.enabled", false)) {
            return;
        }

        List<Player> sleepers = sleepersToAnnounce(event, Bukkit.getWorlds(), Bukkit.getCurrentTick());
        if (sleepers.isEmpty()) {
            return;
        }

        for (Player viewer : Bukkit.getOnlinePlayers()) {
            List<Component> visibleNames = new ArrayList<>();
            for (Player sleeper : PlayerVisibility.visibleTo(viewer, sleepers)) {
                Component nickname = NicknameComponentResolver.forPlayer(sleeper);
                visibleNames.add(nickname != null
                        ? nickname : Component.text(sleeper.getName()));
            }
            if (visibleNames.isEmpty()) {
                continue;
            }

            String format = visibleNames.size() == 1
                    ? plugin.getConfig().getString(
                            "tweaks.sleep-broadcast.single-format", DEFAULT_SINGLE_FORMAT)
                    : plugin.getConfig().getString(
                            "tweaks.sleep-broadcast.multiple-format", DEFAULT_MULTIPLE_FORMAT);
            viewer.sendMessage(formatMessage(format, visibleNames));
        }
    }

    static Component formatMessage(String format, List<Component> sleepers) {
        if (sleepers.size() == 1) {
            return MINI_MESSAGE.deserialize(format,
                    Placeholder.component("player", sleepers.get(0)));
        }
        return MINI_MESSAGE.deserialize(format,
                Placeholder.component("players", joinNames(sleepers)),
                Placeholder.unparsed("count", String.valueOf(sleepers.size())));
    }

    /**
     * Joins names into a natural, human-readable list: {@code "A and B"} for
     * two, {@code "A, B, and C"} for three or more.
     */
    static Component joinNames(List<Component> names) {
        int size = names.size();
        if (size == 2) {
            return Component.empty().append(names.get(0))
                    .append(Component.text(" and ")).append(names.get(1));
        }
        Component result = Component.empty();
        for (int i = 0; i < size; i++) {
            if (i > 0) {
                result = result.append(Component.text(", "));
            }
            if (i == size - 1) {
                result = result.append(Component.text("and "));
            }
            result = result.append(names.get(i));
        }
        return result;
    }
}
