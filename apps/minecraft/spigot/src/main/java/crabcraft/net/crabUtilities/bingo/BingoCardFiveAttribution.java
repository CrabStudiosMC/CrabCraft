package crabcraft.net.crabUtilities.bingo;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.IntSupplier;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/** Entity ownership survives reloads of the same card, but never a reset or card change. */
abstract class BingoCardFiveAttribution extends BingoDetector.Timed {
    private static final long MAX_AGE_MILLIS = 7L * 24 * 60 * 60 * 1_000;
    private final Map<UUID, Long> playerResetAtMillis = new HashMap<>();
    private final IntSupplier activeCardId;

    BingoCardFiveAttribution(JavaPlugin plugin, BiPredicate<Player, BingoTask> tracking,
                             BiConsumer<Player, BingoTask> completion, IntSupplier activeCardId) {
        super(plugin, tracking, completion);
        this.activeCardId = activeCardId;
    }

    record PersistentMarker(UUID playerId, long timestamp, int cardId) {}

    final class MarkerKeys {
        private final NamespacedKey owner, time, card;

        MarkerKeys(String kind, String timestamp) {
            String prefix = "bingo_card5_" + kind + "_";
            owner = new NamespacedKey(plugin, prefix + "owner");
            time = new NamespacedKey(plugin, prefix + timestamp);
            card = new NamespacedKey(plugin, prefix + "card");
        }

        PersistentMarker mark(Entity entity, Player player) {
            int id = activeCardId.getAsInt();
            if (id == Integer.MIN_VALUE) return null;
            var marker = new PersistentMarker(player.getUniqueId(), System.currentTimeMillis(), id);
            var data = entity.getPersistentDataContainer();
            data.set(owner, PersistentDataType.STRING, marker.playerId().toString());
            data.set(time, PersistentDataType.LONG, marker.timestamp());
            data.set(card, PersistentDataType.INTEGER, id);
            return marker;
        }

        PersistentMarker read(Entity entity) {
            var data = entity.getPersistentDataContainer();
            String player = data.get(owner, PersistentDataType.STRING);
            if (player == null) return null;
            Long timestamp = data.get(time, PersistentDataType.LONG);
            Integer id = data.get(card, PersistentDataType.INTEGER);
            if (timestamp == null || id == null) return null;
            try {
                return new PersistentMarker(UUID.fromString(player), timestamp, id);
            } catch (IllegalArgumentException ignored) {
                clear(entity);
                return null;
            }
        }

        void clear(Entity entity) {
            var data = entity.getPersistentDataContainer();
            data.remove(owner);
            data.remove(time);
            data.remove(card);
        }
    }

    final boolean markerIsCurrent(PersistentMarker marker) {
        return markerIsCurrent(marker, System.currentTimeMillis(), MAX_AGE_MILLIS);
    }

    final boolean markerIsCurrent(PersistentMarker marker, long now, long maximumAge) {
        return marker != null && markerMatchesCard(marker.cardId(), activeCardId.getAsInt())
                && isFreshAttribution(marker.timestamp(), now, playerResetAtMillis.getOrDefault(marker.playerId(), 0L), maximumAge);
    }

    static boolean markerMatchesCard(int markerCardId, int currentCardId) {
        return currentCardId != Integer.MIN_VALUE && markerCardId == currentCardId;
    }

    static boolean isFreshAttribution(long timestamp, long now, long playerResetAt, long maximumAge) {
        return timestamp > playerResetAt && timestamp <= now && now - timestamp <= maximumAge;
    }

    @Override
    public void resetPlayer(UUID playerId) {
        super.resetPlayer(playerId);
        playerResetAtMillis.put(playerId, System.currentTimeMillis());
    }

    @Override
    public void clear() {
        super.clear();
        playerResetAtMillis.clear();
    }
}
