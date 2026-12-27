package crabcraft.net.crabUtilities.velocity.moderation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

final class ActivePunishments<K> {
    // Paper enforces one mute snapshot locally. It must cover the entire
    // overlap even if the proxy sends no further changes before expiry.
    private static final Comparator<Punishment> PRIORITY = Comparator
            .comparing(Punishment::expiresAt, Comparator.nullsFirst(Comparator.reverseOrder()))
            .thenComparing(Punishment::id, Comparator.reverseOrder());

    private final ConcurrentHashMap<K, List<Punishment>> entries = new ConcurrentHashMap<>();

    void update(K key, Punishment punishment) {
        entries.compute(key, (ignored, current) -> {
            var next = current == null ? new ArrayList<Punishment>() : new ArrayList<>(current);
            next.removeIf(old -> old.id() == punishment.id() || !old.active());
            if (punishment.active()) next.add(punishment);
            if (next.isEmpty()) return null;
            next.sort(PRIORITY);
            return List.copyOf(next);
        });
    }

    Punishment get(K key) {
        var current = entries.get(key);
        if (current == null) return null;
        var first = current.getFirst();
        if (first.active()) return first;
        // If the longest restriction expired, every shorter one expired too.
        entries.remove(key, current);
        return null;
    }

    boolean isEmpty() {
        return entries.isEmpty();
    }

    Stream<Punishment> all() {
        return entries.values().stream().flatMap(List::stream).filter(Punishment::active).distinct();
    }
}
