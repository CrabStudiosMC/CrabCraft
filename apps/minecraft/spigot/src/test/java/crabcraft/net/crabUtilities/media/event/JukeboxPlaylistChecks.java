package crabcraft.net.crabUtilities.media.event;

import crabcraft.net.crabUtilities.media.audio.AudioEngine;
import crabcraft.net.crabUtilities.media.item.MediaItemCodec;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Items;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.block.Jukebox;
import org.bukkit.craftbukkit.inventory.CraftInventory;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.JukeboxInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.BukkitScheduler;

import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.UUID;
import java.util.function.BiFunction;

/** Exercise Paper's actual event and CraftItemStack with a deterministic next-tick queue. */
public final class JukeboxPlaylistChecks {
  private final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
  private final ItemStack custom = item(Items.MUSIC_DISC_13);
  private final ItemStack vanilla = item(Items.MUSIC_DISC_CAT);
  private ItemStack current = custom;
  private ItemStack next;
  private boolean playlist;
  private long delay;
  private int stops;
  private int reads;
  private int silenced;
  private final CraftInventory chest = new CraftInventory(new SimpleContainer(3));
  private EventExecutor guard;
  private EventExecutor executor;
  private Class<?> type;
  private final AudioEngine audio = new AudioEngine(null);
  private final JukeboxPlaybackListener listener;
  private final Block block;
  private final Jukebox jukebox;

  public JukeboxPlaylistChecks() {
    custom.editPersistentDataContainer(data -> data.set(MediaItemCodec.compatibilityKeys().get("remote"),
      PersistentDataType.STRING, "https://example.org/fixture.wav"));
    UUID worldId = UUID.randomUUID();
    var world = proxy(World.class, (method, args) -> switch (method) {
      case "getUID" -> worldId;
      case "getBlockAt" -> currentJukebox().getBlock();
      case "playEffect" -> { silenced++; yield null; }
      default -> true;
    });
    var above = proxy(Chest.class, (method, args) -> chest);
    var chestBlock = proxy(Block.class, (method, args) -> above);
    var player = proxy(JukeboxInventory.class, (method, args) -> switch (method) {
      case "getRecord" -> current;
      case "setRecord" -> { current = (ItemStack) args[0]; yield null; }
      default -> throw new AssertionError(method);
    });
    var state = proxy(org.bukkit.block.data.type.Jukebox.class, (method, args) -> playlist);
    block = proxy(Block.class, (method, args) -> switch (method) {
      case "getWorld" -> world;
      case "getState" -> currentJukebox();
      case "getRelative" -> chestBlock;
      case "getLocation" -> null;
      default -> 0;
    });
    jukebox = proxy(Jukebox.class, (method, args) -> switch (method) {
      case "getBlock" -> block;
      case "getBlockData" -> state;
      case "getInventory" -> player;
      case "getRecord" -> current.clone();
      case "isPlaying" -> true;
      case "stopPlaying" -> {
        stops++;
        if (next != null) swap(next);
        yield null;
      }
      default -> throw new AssertionError(method);
    });
    var manager = proxy(PluginManager.class, (method, args) -> {
      if (method.equals("registerEvent")) {
        check(Boolean.TRUE.equals(args[5]), "observed cancelled swaps");
        if (args[2] == EventPriority.HIGHEST) {
          guard = (EventExecutor) args[3];
          return null;
        }
        check(args[2] == EventPriority.MONITOR, "validated transfer before other handlers");
        type = (Class<?>) args[0];
        executor = (EventExecutor) args[3];
      }
      return null;
    });
    var scheduler = proxy(BukkitScheduler.class, (method, args) -> {
      delay = (Long) args[2];
      tasks.add((Runnable) args[1]);
      return null;
    });
    var server = proxy(Server.class, (method, args) -> method.equals("getPluginManager") ? manager : scheduler);
    listener = new JukeboxPlaybackListener(proxy(Plugin.class, (method, args) -> server), audio);
  }

  public void verify(boolean supportsPlaylists) {
    try {
      listener.register();
      boolean eventAvailable = getClass().getResource(
        "/io/papermc/paper/event/block/JukeboxPlaylistAdvanceEvent.class") != null;
      check((executor != null) == eventAvailable && (guard != null) == eventAvailable,
        "wrong playlist event capability detection");
      verifyStarts();
      reads = 0;
      listener.complete(jukebox, true);
      check(stops == 1 && tasks.isEmpty(), "standalone disc queued another play");
      if (!supportsPlaylists) return;

      playlist = true;
      var id = MediaItemCodec.playbackId(block);
      if (executor == null) {
        listener.recoverPlaylist(block);
        check(listener.muted(id) && tasks.size() == 1, "playlist without an advance event was ignored");
        tasks.remove().run();
        check(silenced == 1, "missed native audio without the advance event");
        return;
      }
      swap(custom);
      check(listener.muted(id) && delay == 1, "the native start packet would leak before transfer validation");
      swap(vanilla);
      check(!listener.muted(id), "vanilla successor was muted");
      tasks.remove().run();
      check(reads == 0, "stale transfer touched a replacement disc");

      swap(custom);
      current = vanilla;
      tasks.remove().run();
      check(!listener.hasCustomDiscs() && tasks.isEmpty(), "mismatched transfer attempted playback");

      current = custom;
      next = vanilla;
      chest.setItem(2, vanilla);
      listener.complete(jukebox, true);
      check(stops == 2 && !listener.muted(id) && tasks.isEmpty(),
        "natural end muted the next vanilla disc or advanced twice");
      current = custom;
      next = null;
      chest.clear();
      listener.complete(jukebox, true);
      check(current == null && custom.equals(chest.getItem(0)) && tasks.isEmpty(),
        "the last disc was lost, duplicated or restarted");
      check(blocked(0), "the jukebox immediately pulled the finished disc back out");
      chest.setItem(1, vanilla);
      check(!blocked(1), "returning a disc blocked a new song");
      chest.setItem(0, custom.clone());
      check(!blocked(0), "a freshly inserted copy inherited the old disc's pause");

      chest.clear();
      current = vanilla;
      listener.recoverPlaylist(block);
      check(!listener.muted(id) && silenced == 0, "vanilla playback was interrupted");
      current = custom;
      listener.recoverPlaylist(block);
      listener.recoverPlaylist(block);
      check(listener.muted(id) && tasks.size() == 1, "missed or duplicated a native start");
      swap(vanilla);
      tasks.remove().run();
      check(!listener.muted(id) && silenced == 0, "fallback took over a replacement disc");

      current = custom;
      for (int i = 0; i < chest.getSize(); i++) chest.setItem(i, item(Items.STONE));
      listener.complete(jukebox, true);
      check(stops == 3 && listener.muted(id) && current == custom && chest.firstEmpty() == -1,
        "full chest lost an item or leaked vanilla audio");
      tasks.remove().run(); // No voice API in the fixture. The failed disc should advance.
      check(silenced == 1, "client kept playing the underlying vanilla disc");
      tasks.remove().run(); // No other playable disc, so Minecraft repeats the same failed disc.
      check(stops == 4 && delay == 600 && listener.muted(id), "failed sources could spin every tick");
      swap(vanilla);
      tasks.remove().run();
      check(!listener.hasCustomDiscs() && stops == 4 && tasks.isEmpty(), "late retry stopped another track");

      current = custom;
      next = vanilla;
      listener.complete(jukebox, false);
      check(stops == 5 && !listener.muted(id) && delay == 1, "a failed source delayed a working successor");
      tasks.remove().run();
      var other = custom.clone();
      other.editPersistentDataContainer(data -> data.set(MediaItemCodec.compatibilityKeys().get("remote"),
        PersistentDataType.STRING, "https://example.org/second.wav"));
      current = custom;
      next = other;
      listener.complete(jukebox, false);
      next = custom;
      tasks.remove().run(); // Superseded empty-chest fallback.
      tasks.remove().run(); // Second source fails and swaps back to the first.
      tasks.remove().run();
      tasks.remove().run();
      check(stops == 7 && delay == 600 && tasks.size() == 1, "all-failed playlist did not pause after one loop");
      swap(vanilla);
      tasks.remove().run();
      check(!listener.muted(id) && tasks.isEmpty(), "a replacement inherited the failure cooldown");
    } finally {
      audio.shutdown();
    }
  }

  private Jukebox currentJukebox() {
    reads++;
    return jukebox;
  }

  private void verifyStarts() {
    int[] sent = {0};
    Runnable start = () -> listener.checkVanillaStart(block.getWorld(), 0, 0, 0, 0, () -> sent[0]++);
    start.run();
    check(reads == 0 && sent[0] == 0, "packet thread inspected the world or leaked the manual disc title");
    tasks.remove().run();
    check(sent[0] == 0, "manual custom disc showed its underlying song");
    playlist = true;
    current = vanilla;
    start.run();
    current = custom;
    tasks.remove().run();
    check(sent[0] == 0, "early packet escaped before the chest transfer was recognised");
    current = vanilla;
    start.run();
    tasks.remove().run();
    check(sent[0] == 1 && tasks.isEmpty(), "ordinary disc start was lost or duplicated");
    current = custom;
    playlist = false;
  }

  private boolean blocked(int slot) {
    try {
      var empty = CraftItemStack.asBukkitMirror(net.minecraft.world.item.ItemStack.EMPTY);
      var event = (Event) type.getConstructors()[0].newInstance(block, chest, slot, chest.getItem(slot), empty);
      guard.execute(listener, event);
      return ((org.bukkit.event.Cancellable) event).isCancelled();
    } catch (Exception e) {
      throw new AssertionError(e);
    }
  }

  private void swap(ItemStack incoming) {
    try {
      Event event = (Event) type.getConstructors()[0].newInstance(block, null, 2, incoming, current);
      executor.execute(listener, event);
      current = incoming;
    } catch (Exception e) {
      throw new AssertionError(e);
    }
  }

  private static ItemStack item(net.minecraft.world.item.Item item) {
    return CraftItemStack.asBukkitCopy(new net.minecraft.world.item.ItemStack(item));
  }

  private static <T> T proxy(Class<T> type, BiFunction<String, Object[], Object> handle) {
    return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
      (instance, method, args) -> handle.apply(method.getName(), args)));
  }

  private static void check(boolean condition, String message) {
    if (!condition) throw new AssertionError(message);
  }
}
