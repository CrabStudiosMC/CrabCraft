package crabcraft.net.crabUtilities.afk;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Main-thread activity updates with thread-safe placeholder reads. */
final class AfkTracker {

    private final long idleNanos;
    private final Map<UUID, State> players = new ConcurrentHashMap<>();

    AfkTracker(long idleNanos) {
        this.idleNanos = idleNanos;
    }

    void add(UUID uuid, long now) {
        players.put(uuid, new State(now));
    }

    boolean recordActivity(UUID uuid, long now) {
        State state = players.get(uuid);
        if (state == null) return false;
        state.lastActivity = now;
        if (!state.afk) return false;
        state.afk = false;
        return true;
    }

    boolean toggle(UUID uuid, long now) {
        State state = players.computeIfAbsent(uuid, ignored -> new State(now));
        state.lastActivity = now;
        state.afk = !state.afk;
        return state.afk;
    }

    boolean markIdle(UUID uuid, long now) {
        State state = players.get(uuid);
        if (state == null || state.afk || now - state.lastActivity < idleNanos) return false;
        state.afk = true;
        return true;
    }

    boolean isAfk(UUID uuid) {
        State state = players.get(uuid);
        return state != null && state.afk;
    }

    void remove(UUID uuid) {
        players.remove(uuid);
    }

    void clear() {
        players.clear();
    }

    // Movement is frequent. Only the flag is read by asynchronous placeholders.
    private static final class State {
        long lastActivity;
        volatile boolean afk;

        State(long now) {
            lastActivity = now;
        }
    }
}
