package crabcraft.net.crabUtilities.media.event;

import crabcraft.net.crabUtilities.media.audio.AudioEngine;
import crabcraft.net.crabUtilities.media.item.MediaItemCodec;
import net.minecraft.world.item.Items;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Jukebox;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.inventory.ItemStack;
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
    var world = proxy(World.class, (method, args) -> method.equals("getUID") ? worldId : true);
    var state = proxy(org.bukkit.block.data.type.Jukebox.class, (method, args) -> playlist);
    block = proxy(Block.class, (method, args) -> switch (method) {
      case "getWorld" -> world;
      case "getState" -> currentJukebox();
      default -> 0;
    });
    jukebox = proxy(Jukebox.class, (method, args) -> switch (method) {
      case "getBlock" -> block;
      case "getBlockData" -> state;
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
        check(args[2] == EventPriority.MONITOR && Boolean.TRUE.equals(args[5]), "observed cancelled swaps");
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
      check((executor != null) == supportsPlaylists, "wrong playlist capability detection");
      listener.complete(jukebox, true);
      check(stops == 1 && tasks.isEmpty(), "standalone disc queued another play");
      if (!supportsPlaylists) return;

      playlist = true;
      var id = MediaItemCodec.playbackId(block);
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
      listener.complete(jukebox, true);
      check(stops == 2 && !listener.muted(id), "natural end muted the next vanilla disc or advanced twice");
      tasks.remove().run();
      current = custom;
      next = null;
      listener.complete(jukebox, true);
      check(stops == 3 && listener.muted(id), "empty-chest repeat leaked vanilla audio");
      tasks.remove().run(); // No voice API in the fixture. The failed disc should advance.
      tasks.remove().run(); // The empty chest returns the same failed disc.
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
