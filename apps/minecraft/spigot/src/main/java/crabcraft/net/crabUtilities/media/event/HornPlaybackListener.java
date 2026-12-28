package crabcraft.net.crabUtilities.media.event;

import crabcraft.net.crabUtilities.media.MediaFeature;
import crabcraft.net.crabUtilities.media.audio.AudioEngine;
import crabcraft.net.crabUtilities.media.item.MediaItemCodec;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** Starts entity-following playback when a player uses an encoded goat horn. */
public final class HornPlaybackListener implements Listener {
  private final AudioEngine audio;

  public HornPlaybackListener(AudioEngine audio) {
    this.audio = audio;
  }

  @EventHandler(priority = EventPriority.MONITOR)
  public void onQuit(PlayerQuitEvent event) {
    audio.stopHorn(event.getPlayer().getUniqueId());
  }

  @EventHandler(priority = EventPriority.HIGHEST)
  public void onHornUse(PlayerInteractEvent event) {
    if (event.getHand() != EquipmentSlot.HAND || event.useItemInHand() == Event.Result.DENY) return;
    Action action = event.getAction();
    if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;

    ItemStack item = event.getItem();
    if (!MediaItemCodec.isHorn(item)) return;
    Player player = event.getPlayer();
    if (wouldUseClickedBlock(action, event.getClickedBlock(), player)) return;
    if (player.hasCooldown(Material.GOAT_HORN)) return;

    MediaItemCodec.HornData horn = MediaItemCodec.readHorn(item);
    if (!audio.playHorn(player, horn.source(), horn.volume())) return;
    int cooldown = MediaFeature.get().getMediaConfig().horns().cooldownTicks();
    Bukkit.getScheduler().runTask(MediaFeature.get().getJavaPlugin(), () -> {
      if (player.isOnline()) player.setCooldown(Material.GOAT_HORN, cooldown);
    });
  }

  private static boolean wouldUseClickedBlock(Action action, Block clicked, Player player) {
    return action == Action.RIGHT_CLICK_BLOCK
      && clicked != null
      && clicked.getType().isInteractable()
      && !player.isSneaking();
  }
}
