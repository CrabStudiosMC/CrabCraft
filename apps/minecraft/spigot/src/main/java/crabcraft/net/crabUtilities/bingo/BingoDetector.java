package crabcraft.net.crabUtilities.bingo;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;

/** Lifecycle shared by the event-driven weekly bingo detector groups. */
public interface BingoDetector extends Listener {
    void resetPlayer(UUID playerId);

    void clear();

    /** A delayed confirmation is valid until this player's next reset or a card change. */
    abstract class Timed implements BingoDetector {
        static final int MAX_TRANSIENT_ENTRIES = 4_096;

        final JavaPlugin plugin;
        final BiPredicate<Player, BingoTask> tracking;
        final BiConsumer<Player, BingoTask> completion;
        private final Map<UUID, AttemptToken> tokens = new HashMap<>();

        Timed(
                JavaPlugin plugin,
                BiPredicate<Player, BingoTask> tracking,
                BiConsumer<Player, BingoTask> completion) {
            this.plugin = plugin;
            this.tracking = tracking;
            this.completion = completion;
        }

        // Multiple pending events for one player share a token. Never reuse it after a reset.
        static final class AttemptToken {
            private AttemptToken() {}
        }

        final AttemptToken attemptToken(UUID playerId) {
            return tokens.computeIfAbsent(playerId, ignored -> new AttemptToken());
        }

        final boolean isCurrent(UUID playerId, AttemptToken token) {
            return token != null && tokens.get(playerId) == token;
        }

        @Override
        public void resetPlayer(UUID playerId) {
            tokens.remove(playerId);
        }

        @Override
        public void clear() {
            tokens.clear();
        }

        static <K, V> void putBounded(Map<K, V> map, K key, V value) {
            if (map.size() >= MAX_TRANSIENT_ENTRIES && !map.containsKey(key)) {
                map.remove(map.keySet().iterator().next());
            }
            map.put(key, value);
        }
    }

    static boolean isFresh(int earlier, int current, int maximumAge) {
        int age = current - earlier;
        return age >= 0 && age <= maximumAge;
    }

    /** World coordinates survive delayed checks without retaining a live block or chunk. */
    record BlockKey(UUID worldId, int x, int y, int z) {
        static BlockKey from(Block block) {
            return new BlockKey(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
        }

        static BlockKey from(BlockState state) {
            return new BlockKey(state.getWorld().getUID(), state.getX(), state.getY(), state.getZ());
        }

        static BlockKey from(Location location) {
            return new BlockKey(location.getWorld().getUID(),
                    location.getBlockX(), location.getBlockY(), location.getBlockZ());
        }

        BlockKey relative(BlockFace face) {
            return new BlockKey(worldId, x + face.getModX(), y + face.getModY(), z + face.getModZ());
        }

        BlockKey withY(int nextY) {
            return new BlockKey(worldId, x, nextY, z);
        }

        Block resolve() {
            World world = Bukkit.getWorld(worldId);
            return world == null ? null : world.getBlockAt(x, y, z);
        }
    }
}
