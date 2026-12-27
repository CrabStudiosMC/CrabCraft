package crabcraft.net.crabUtilities.media.event;

import crabcraft.net.crabUtilities.media.MediaFeature;
import crabcraft.net.crabUtilities.media.audio.AudioEngine;
import crabcraft.net.crabUtilities.media.item.MediaItemCodec;
import io.papermc.paper.event.block.JukeboxPlaylistAdvanceEvent;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Effect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.Jukebox;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.ItemStack;

/** Owns the complete lifecycle of audio attached to jukebox blocks. */
public final class JukeboxPlaybackListener implements Listener {

  @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
  public void onPlayerUsesJukebox(PlayerInteractEvent event) {
    if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
    Block block = event.getClickedBlock();
    if (block == null || block.getType() != Material.JUKEBOX) return;

    ItemStack held = event.getItem();
    if (!MediaItemCodec.jukeboxHasRecord(block)
      && held != null
      && !event.getPlayer().isSneaking()
      && MediaItemCodec.isDisc(held)) {
      insertByPlayer(event, block, held);
      return;
    }

    if (!MediaItemCodec.jukeboxHasRecord(block)) return;
    ItemStack nonNullHeld = held == null ? ItemStack.empty() : held;
    if (event.getPlayer().isSneaking() && !nonNullHeld.isEmpty()) return;
    Jukebox jukebox = (Jukebox) block.getState();
    if (MediaItemCodec.isDisc(jukebox.getRecord())) {
      AudioEngine.getInstance().stopPlaying(block);
    }
  }

  private static void insertByPlayer(PlayerInteractEvent event, Block block, ItemStack held) {
    event.setCancelled(true);
    start(block, MediaItemCodec.readDisc(held));

    ItemStack placed = held.clone();
    placed.setAmount(1);
    held.subtract();

    Jukebox jukebox = (Jukebox) block.getState();
    jukebox.setRecord(placed);
    jukebox.update();
    ((Jukebox) block.getState()).startPlaying();
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void onHopperInsert(InventoryMoveItemEvent event) {
    if (!MediaFeature.get().getMediaConfig().isAllowHoppers()) return;
    Location destination = event.getDestination().getLocation();
    if (destination == null) return;
    Block block = destination.getBlock();
    if (block.getType() != Material.JUKEBOX
      || MediaItemCodec.jukeboxHasRecord(block)
      || AudioEngine.getInstance().isPlaying(block)
      || !MediaItemCodec.isDisc(event.getItem())) return;

    schedulePlayback(block, event.getItem());
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void onPlaylistAdvance(JukeboxPlaylistAdvanceEvent event) {
    // A playlist swap is not a hopper transfer. Apply the same opt-out for
    // automatic remote audio and wait for Paper to commit the inventory change.
    if (!MediaFeature.get().getMediaConfig().isAllowHoppers()) return;
    ItemStack next = event.getNextDisc();
    if (MediaItemCodec.isDisc(next)) schedulePlayback(event.getBlock(), next);
  }

  public static void resumeLoadedPlaylists() {
    if (!canResumePlaylists()) return;
    for (var world : Bukkit.getWorlds()) {
      for (Chunk chunk : world.getLoadedChunks()) resumePlaylists(chunk);
    }
  }

  @EventHandler(priority = EventPriority.MONITOR)
  public void onChunkLoad(ChunkLoadEvent event) {
    if (!event.isNewChunk() && canResumePlaylists()) resumePlaylists(event.getChunk());
  }

  @EventHandler(priority = EventPriority.MONITOR)
  public void onChunkUnload(ChunkUnloadEvent event) {
    AudioEngine.getInstance().stopPlayingInChunk(event.getChunk());
  }

  private static boolean canResumePlaylists() {
    return MediaFeature.get().getMediaConfig().isAllowHoppers() && AudioEngine.getInstance().isReady();
  }

  // A saved playlist restores the song clock without a transfer event. A
  // single disc can then replay forever without another inventory change.
  private static void resumePlaylists(Chunk chunk) {
    if (!chunk.isLoaded()) return;
    for (var state : chunk.getTileEntities(block -> block.getType() == Material.JUKEBOX, false)) {
      if (!(state instanceof Jukebox jukebox) || !jukebox.isPlaying()
        || !(jukebox.getBlockData() instanceof org.bukkit.block.data.type.Jukebox data)
        || !data.isPlaylistMode()) continue;
      ItemStack record = jukebox.getRecord();
      if (MediaItemCodec.isDisc(record)) beginPlayback(jukebox.getBlock(), record);
    }
  }

  private static void schedulePlayback(Block block, ItemStack incoming) {
    ItemStack expected = incoming.asOne();
    Bukkit.getScheduler().runTaskLater(
      MediaFeature.get().getJavaPlugin(),
      () -> beginIfTransferArrived(block, expected),
      1L);
  }

  private static void beginIfTransferArrived(Block block, ItemStack expected) {
    if (!canResumePlaylists() || !block.getWorld().isChunkLoaded(block.getX() >> 4, block.getZ() >> 4)
      || !(block.getState() instanceof Jukebox jukebox) || !jukebox.isPlaying()) return;
    ItemStack actual = jukebox.getRecord();
    if (!transferCompleted(actual.isEmpty(), actual.isSimilar(expected))) return;
    beginPlayback(block, actual);
  }

  private static void beginPlayback(Block block, ItemStack actual) {
    if (AudioEngine.getInstance().isPlaying(block)) return;
    start(block, MediaItemCodec.readDisc(actual));
    // Only silence the client. Stopping the block itself advances the playlist.
    if (AudioEngine.getInstance().isPlaying(block)) {
      block.getWorld().playEffect(block.getLocation(), Effect.RECORD_STOP, 0);
    }
  }

  static boolean transferCompleted(boolean placedDiscEmpty, boolean placedDiscMatches) {
    return !placedDiscEmpty && placedDiscMatches;
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void onHopperRemove(InventoryMoveItemEvent event) {
    Location source = event.getSource().getLocation();
    if (source == null || source.getBlock().getType() != Material.JUKEBOX) return;
    if (MediaItemCodec.isDisc(event.getItem())) {
      AudioEngine.getInstance().stopPlaying(source.getBlock());
    }
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void onBlockBreak(BlockBreakEvent event) {
    stopIfJukebox(event.getBlock());
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void onExplosion(EntityExplodeEvent event) {
    event.blockList().forEach(JukeboxPlaybackListener::stopIfJukebox);
  }

  private static void stopIfJukebox(Block block) {
    if (block.getType() == Material.JUKEBOX) AudioEngine.getInstance().stopPlaying(block);
  }

  private static void start(Block block, MediaItemCodec.DiscData disc) {
    // The native song player still emits notes every second, above the chest
    // when in playlist mode. No additional per-track particle task is needed.
    AudioEngine.getInstance().play(block, disc.source(), disc.volume(), disc.range());
  }
}
