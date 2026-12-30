package crabcraft.net.crabUtilities.media.audio;

import crabcraft.net.crabUtilities.media.MediaFeature;
import crabcraft.net.crabUtilities.media.item.MediaItemCodec;
import de.maxhenkel.voicechat.api.ServerPlayer;
import net.kyori.adventure.text.Component;
import net.minecraft.world.item.JukeboxSongPlayer;
import org.bukkit.block.Block;
import org.bukkit.block.Jukebox;
import org.bukkit.craftbukkit.block.CraftJukebox;
import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/** Keep the native song clock alive and show five seconds of title on entry. Main thread only. */
final class JukeboxDisplay {
  private final Block block;
  private final MediaItemCodec.DiscData disc;
  private final BiConsumer<Jukebox, Boolean> onComplete;
  private final Supplier<Collection<ServerPlayer>> listeners;
  private final Set<UUID> present = new HashSet<>();
  private final Map<UUID, Integer> showUntil = new HashMap<>();
  private int seconds;
  volatile Component nowPlaying;

  JukeboxDisplay(Block block, MediaItemCodec.DiscData disc, Supplier<Collection<ServerPlayer>> listeners,
                 BiConsumer<Jukebox, Boolean> onComplete) {
    this.block = block;
    this.disc = disc;
    this.listeners = listeners;
    this.onComplete = onComplete;
  }

  private Jukebox current() {
    if (!block.getWorld().isChunkLoaded(block.getX() >> 4, block.getZ() >> 4)
        || !(block.getState(false) instanceof Jukebox jukebox) || !jukebox.isPlaying()) return null;
    var item = jukebox.getInventory().getRecord();
    return MediaItemCodec.isDisc(item) && disc.equals(MediaItemCodec.readDisc(item)) ? jukebox : null;
  }

  static void keepPlaying(JukeboxSongPlayer player) {
    // On 26.4+, stopPlaying() immediately swaps records. Rewind the clock without a stop or a packet.
    if (player.song != null && player.getSong().hasFinished(player.getTicksSinceSongStarted() + 20)) {
      player.setSongWithoutPlaying(player.song, 0);
    }
  }

  boolean tick() {
    Jukebox jukebox = current();
    if (jukebox == null) return false;
    if (jukebox instanceof CraftJukebox craft) keepPlaying(craft.getBlockEntity().getSongPlayer());
    // Minecraft emits the note particles itself, above the chest when in playlist mode.
    seconds++;
    Component title = nowPlaying;
    if (title == null) return true;
    present.clear();
    for (ServerPlayer listener : listeners.get()) {
      UUID id = listener.getUuid();
      present.add(id);
      if (seconds < showUntil.computeIfAbsent(id, ignored -> seconds + 5)
          && listener.getPlayer() instanceof Player player
          && !MediaFeature.get().getJavaPlugin().isVanished(player)) player.sendActionBar(title);
    }
    showUntil.keySet().retainAll(present);
    return true;
  }

  void message(Component message) {
    for (ServerPlayer listener : listeners.get()) {
      if (listener.getPlayer() instanceof Player player) player.sendMessage(message);
    }
  }

  void complete(boolean success) {
    Jukebox jukebox = current();
    if (jukebox != null) onComplete.accept(jukebox, success);
  }
}
