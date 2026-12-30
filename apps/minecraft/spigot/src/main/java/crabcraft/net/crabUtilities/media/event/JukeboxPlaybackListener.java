package crabcraft.net.crabUtilities.media.event;

import crabcraft.net.crabUtilities.media.VoiceMediaRegistry;
import crabcraft.net.crabUtilities.media.audio.AudioEngine;
import crabcraft.net.crabUtilities.media.item.MediaItemCodec;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import org.bukkit.Chunk;
import org.bukkit.Effect;
import org.bukkit.GameEvent;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.block.Jukebox;
import org.bukkit.craftbukkit.block.CraftJukebox;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.EventException;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.GenericGameEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

/** Owns the complete lifecycle of audio attached to jukebox blocks. */
public final class JukeboxPlaybackListener implements Listener {
  private static final String PLAYLIST_EVENT = "io.papermc.paper.event.block.JukeboxPlaylistAdvanceEvent";
  private final Plugin plugin;
  private final AudioEngine audio;
  private final BooleanSupplier allowAutomatic;
  // The native start packet precedes the next tick's inventory validation.
  private record Pending(ItemStack disc, String firstFailure) {}
  private final Map<UUID, Pending> incoming = new ConcurrentHashMap<>();
  // Remember the exact stack only while the chest owns it. Never persist a marker on the item.
  private record Returned(UUID jukebox, int slot) {}
  private final Map<net.minecraft.world.item.ItemStack, Returned> returned = new WeakHashMap<>();
  private Method playlistMode;

  public JukeboxPlaybackListener(Plugin plugin, AudioEngine audio) {
    this(plugin, audio, () -> true);
  }

  public JukeboxPlaybackListener(Plugin plugin, AudioEngine audio, BooleanSupplier allowAutomatic) {
    this.plugin = plugin;
    this.audio = audio;
    this.allowAutomatic = allowAutomatic;
  }

  public void register() {
    var manager = plugin.getServer().getPluginManager();
    manager.registerEvents(this, plugin);
    // Early 26.4 builds support chest playlists without Paper's advance event.
    try {
      playlistMode = org.bukkit.block.data.type.Jukebox.class.getMethod("isPlaylistMode");
    } catch (NoSuchMethodException ignored) {
      return;
    }
    try {
      var type = Class.forName(PLAYLIST_EVENT).asSubclass(BlockEvent.class);
      var next = type.getMethod("getNextDisc");
      var inventory = type.getMethod("getPlaylistInventory");
      var slot = type.getMethod("getSlot");
      var current = type.getMethod("getCurrentDisc");
      manager.registerEvent(type, this, EventPriority.HIGHEST, (listener, event) -> {
        if (returned.isEmpty() || !allowAutomatic.getAsBoolean()) return;
        try {
          Inventory chest = (Inventory) inventory.invoke(event);
          int position = (int) slot.invoke(event);
          ItemStack item = chest.getItem(position);
          if (item == null) return;
          var stack = CraftItemStack.unwrap(item);
          var held = returned.get(stack);
          if (held == null) return;
          if (held.slot() == position && held.jukebox().equals(MediaItemCodec.playbackId(((BlockEvent) event).getBlock()))
              && ((ItemStack) current.invoke(event)).isEmpty()) {
            ((Cancellable) event).setCancelled(true);
          } else {
            returned.remove(stack);
          }
        } catch (ReflectiveOperationException e) {
          throw new EventException(e);
        }
      }, plugin, true);
      manager.registerEvent(type, this, EventPriority.MONITOR, (listener, event) -> {
        try {
          onPlaylistAdvance(((BlockEvent) event).getBlock(), (ItemStack) next.invoke(event));
        } catch (ReflectiveOperationException e) {
          throw new EventException(e);
        }
      }, plugin, true);
    } catch (ClassNotFoundException ignored) {
      // The jukebox play signal below still fires.
    } catch (NoSuchMethodException e) {
      plugin.getLogger().warning("Unsupported Paper jukebox playlist event: " + e.getMessage());
    }
  }

  public boolean hasCustomDiscs() {
    return !incoming.isEmpty() || audio.hasActiveDiscs();
  }

  public boolean muted(UUID id) {
    return incoming.containsKey(id) || audio.isPlaying(id);
  }

  // A chest can start a record before the first playlist callback. Inspect the committed item on the server thread.
  public void checkVanillaStart(World world, int x, int y, int z, int song, Runnable send) {
    plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
      if (!world.isChunkLoaded(x >> 4, z >> 4) || muted(MediaItemCodec.playbackId(world.getUID(), x, y, z))) return;
      var block = world.getBlockAt(x, y, z);
      if (!(block.getState(false) instanceof Jukebox jukebox) || !jukebox.isPlaying()) return;
      if (MediaItemCodec.isDisc(jukebox.getRecord())) {
        if (canResume()) recoverPlaylist(block);
        return;
      }
      // A stop or swap can overtake the deferred packet.
      if (jukebox instanceof CraftJukebox craft) {
        var entity = craft.getBlockEntity();
        var songs = entity.getLevel().registryAccess().lookupOrThrow(Registries.JUKEBOX_SONG);
        if (songs.getId(entity.getSongPlayer().getSong()) != song) return;
      }
      send.run();
    }, 1L);
  }

  @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
  public void onPlayerUsesJukebox(PlayerInteractEvent event) {
    if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
    Block block = event.getClickedBlock();
    if (block == null || block.getType() != Material.JUKEBOX) return;

    ItemStack held = event.getItem();
    if (!(block.getState(false) instanceof Jukebox jukebox)) return;
    if (!jukebox.hasRecord()) {
      if (!event.getPlayer().isSneaking() && MediaItemCodec.isDisc(held)) {
        event.setCancelled(true);
        if (audio.play(block, MediaItemCodec.readDisc(held), event.getPlayer(), this::complete)) {
          jukebox.getInventory().setRecord(held.asOne());
          held.subtract();
        }
      }
      return;
    }
    if (event.getPlayer().isSneaking() && held != null && !held.isEmpty()) return;
    if (MediaItemCodec.isDisc(jukebox.getRecord())) cancel(block);
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void onHopperInsert(InventoryMoveItemEvent event) {
    if (event.getSource().getType() == InventoryType.JUKEBOX) {
      Location source = event.getSource().getLocation();
      if (source != null && MediaItemCodec.isDisc(event.getItem())) {
        cancel(source.getBlock());
      }
    }
    if (event.getDestination().getType() != InventoryType.JUKEBOX
        || !allowAutomatic.getAsBoolean()
        || !MediaItemCodec.isDisc(event.getItem())) return;
    Location destination = event.getDestination().getLocation();
    if (destination == null) return;
    Block block = destination.getBlock();
    if (block.getType() == Material.JUKEBOX && !audio.isPlaying(block)) {
      expect(block, event.getItem(), null, 1L);
    }
  }

  /** Called before Paper swaps items. Minecraft selects the next slot. */
  void onPlaylistAdvance(Block block, ItemStack next) {
    Pending previous = hasCustomDiscs() ? cancel(block) : null;
    if (allowAutomatic.getAsBoolean() && MediaItemCodec.isDisc(next)) {
      expect(block, next, previous == null ? null : previous.firstFailure(), 1L);
    }
  }

  @EventHandler(priority = EventPriority.MONITOR)
  public void onJukeboxPlay(GenericGameEvent event) {
    if (event.isAsynchronous() || event.getEvent() != GameEvent.JUKEBOX_PLAY || !canResume()) return;
    recoverPlaylist(event.getLocation().getBlock());
  }

  // Minecraft emits this signal on the first playing tick and once per second thereafter.
  void recoverPlaylist(Block block) {
    if (muted(MediaItemCodec.playbackId(block)) || !(block.getState(false) instanceof Jukebox jukebox)
        || !jukebox.isPlaying() || !isPlaylist(jukebox)) return;
    var disc = jukebox.getRecord();
    if (!MediaItemCodec.isDisc(disc)) return;
    expect(block, disc, null, 1L);
  }

  public void resumeLoadedPlaylists() {
    if (!canResume()) return;
    for (var world : plugin.getServer().getWorlds()) {
      for (Chunk chunk : world.getLoadedChunks()) resumePlaylists(chunk);
    }
  }

  @EventHandler(priority = EventPriority.MONITOR)
  public void onChunkLoad(ChunkLoadEvent event) {
    if (!event.isNewChunk() && canResume()) resumePlaylists(event.getChunk());
  }

  @EventHandler(priority = EventPriority.MONITOR)
  public void onChunkUnload(ChunkUnloadEvent event) {
    if (!hasCustomDiscs()) return;
    for (var state : event.getChunk().getTileEntities(block -> block.getType() == Material.JUKEBOX, false)) {
      cancel(state.getBlock());
    }
  }

  private boolean canResume() {
    return playlistMode != null && allowAutomatic.getAsBoolean() && audio.isReady()
      && VoiceMediaRegistry.getInstance().isAttached();
  }

  private boolean isPlaylist(Jukebox jukebox) {
    try {
      return playlistMode != null && (boolean) playlistMode.invoke(jukebox.getBlockData());
    } catch (ReflectiveOperationException e) {
      plugin.getLogger().warning("Cannot read jukebox playlist mode: " + e.getMessage());
      return false;
    }
  }

  // Restoring the song clock does not trigger a transfer event. Leave standalone and idle discs alone.
  private void resumePlaylists(Chunk chunk) {
    if (!chunk.isLoaded()) return;
    for (var state : chunk.getTileEntities(block -> block.getType() == Material.JUKEBOX, false)) {
      if (!(state instanceof Jukebox jukebox) || !jukebox.isPlaying() || !isPlaylist(jukebox)
          || !MediaItemCodec.isDisc(jukebox.getRecord())) continue;
      Block block = jukebox.getBlock();
      if (!muted(MediaItemCodec.playbackId(block)) && audio.resume(jukebox, this::complete)) {
        block.getWorld().playEffect(block.getLocation(), Effect.RECORD_STOP, 0);
      }
    }
  }

  void complete(Jukebox jukebox, boolean success) {
    complete(jukebox, success, null);
  }

  private void complete(Jukebox jukebox, boolean success, String firstFailure) {
    if (allowAutomatic.getAsBoolean() && isPlaylist(jukebox)) {
      ItemStack current = jukebox.getRecord();
      if (success) {
        if (returnLastDisc(jukebox, current)) return;
        // Let Minecraft return the disc to the next slot. Do not mute a vanilla successor.
        jukebox.stopPlaying();
        recoverPlaylist(jukebox.getBlock());
        return;
      }
      if (firstFailure == null) firstFailure = MediaItemCodec.readDisc(current).source();
      // Carry the failure through the synchronous swap or a repeat of the same disc.
      expect(jukebox.getBlock(), current, firstFailure, 1L);
    }
    jukebox.stopPlaying();
  }

  private boolean returnLastDisc(Jukebox jukebox, ItemStack disc) {
    var block = jukebox.getBlock();
    if (!(block.getRelative(BlockFace.UP).getState(false) instanceof Chest chest)) return false;
    var inventory = chest.getBlockInventory();
    int slot = inventory.firstEmpty();
    if (slot < 0) return false;
    // If another record is queued, stopPlaying performs the entire swap atomically.
    for (var item : inventory.getStorageContents()) {
      if (item != null && CraftItemStack.unwrap(item).has(DataComponents.JUKEBOX_PLAYABLE)) return false;
    }
    var player = jukebox.getInventory();
    if (!disc.equals(player.getRecord())) return false;
    player.setRecord(null);
    inventory.setItem(slot, disc);
    returned.put(CraftItemStack.unwrap(inventory.getItem(slot)), new Returned(MediaItemCodec.playbackId(block), slot));
    return true;
  }

  private void expect(Block block, ItemStack disc, String firstFailure, long delay) {
    UUID id = MediaItemCodec.playbackId(block);
    Pending expected = new Pending(disc.asOne(), firstFailure);
    incoming.put(id, expected);
    plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
      if (incoming.get(id) != expected) return;
      try {
        if (!allowAutomatic.getAsBoolean() || !block.getWorld().isChunkLoaded(block.getX() >> 4, block.getZ() >> 4)
            || !(block.getState(false) instanceof Jukebox jukebox) || !jukebox.isPlaying()) return;
        ItemStack actual = jukebox.getRecord();
        if (!transferCompleted(actual.isEmpty(), actual.isSimilar(expected.disc()))) return;
        // Stop any native sound that reached the client before the transfer was observed.
        block.getWorld().playEffect(block.getLocation(), Effect.RECORD_STOP, 0);
        var data = MediaItemCodec.readDisc(actual);
        // Skip unavailable discs immediately. Back off only when the playlist loops without playing.
        if (data.source().equals(firstFailure)) {
          expect(block, actual, null, 600L);
        } else if (!audio.play(block, data, null, (box, ok) -> complete(box, ok, firstFailure))) {
          complete(jukebox, false, firstFailure);
        }
      } finally {
        if (incoming.get(id) == expected) incoming.remove(id);
      }
    }, delay);
  }

  private Pending cancel(Block block) {
    UUID id = MediaItemCodec.playbackId(block);
    Pending previous = incoming.remove(id);
    audio.stopPlaying(id);
    return previous;
  }

  static boolean transferCompleted(boolean placedDiscEmpty, boolean placedDiscMatches) {
    return !placedDiscEmpty && placedDiscMatches;
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void onBlockBreak(BlockBreakEvent event) {
    stopIfJukebox(event.getBlock());
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void onExplosion(EntityExplodeEvent event) {
    if (hasCustomDiscs()) {
      event.blockList().forEach(this::stopIfJukebox);
    }
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void onBlockExplosion(BlockExplodeEvent event) {
    if (hasCustomDiscs()) {
      event.blockList().forEach(this::stopIfJukebox);
    }
  }

  private void stopIfJukebox(Block block) {
    if (block.getType() == Material.JUKEBOX) cancel(block);
  }
}
