package crabcraft.net.crabUtilities.velocity.moderation;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public final class ActivePunishmentsRegressionTest {
    public static void main(String[] args) {
        var uuid = UUID.randomUUID();
        var address = "192.0.2." + ThreadLocalRandom.current().nextInt(1, 255);
        checkOverlap(uuid, uuid, null);
        checkOverlap(address, uuid, address);
    }

    private static <K> void checkOverlap(K key, UUID uuid, String address) {
        var cache = new ActivePunishments<K>();
        long now = Instant.now().getEpochSecond();
        int id = ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE - 2);
        var shorter = entry(id, uuid, address, now + 60, null);
        var longer = entry(id + 1, uuid, address, now + 120, null);
        var permanent = entry(id + 2, uuid, address, null, null);
        cache.update(key, longer);
        cache.update(key, shorter);
        if (cache.get(key) != longer) throw new AssertionError("Shorter restriction hid a longer one");
        cache.update(key, permanent);
        cache.update(key, shorter);
        if (cache.get(key) != permanent) throw new AssertionError("Permanent restriction lost priority");
        cache.update(key, entry(permanent.id(), uuid, address, null, now));
        if (cache.get(key) != longer) throw new AssertionError("Undo cleared a separate restriction");
        cache.update(key, entry(longer.id(), uuid, address, now - 1, null));
        if (cache.get(key) != shorter) throw new AssertionError("Expired edit cleared a separate restriction");
        cache.update(key, entry(shorter.id(), uuid, address, shorter.expiresAt(), now));
        if (cache.get(key) != null) throw new AssertionError("Final removal left a stale restriction");
    }

    private static Punishment entry(int id, UUID uuid, String address, Long expiry, Long removed) {
        return new Punishment(id, uuid, uuid.toString(), address == null ? "mute" : "ban",
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), Instant.now().getEpochSecond() - 60,
                expiry, address, null, removed, null, address == null ? List.of() : List.of(uuid));
    }
}
