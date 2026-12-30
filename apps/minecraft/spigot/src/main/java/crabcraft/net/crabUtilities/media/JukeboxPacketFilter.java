package crabcraft.net.crabUtilities.media;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListener;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockEntityData;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEffect;
import crabcraft.net.crabUtilities.PacketEventsCompatibility;
import crabcraft.net.crabUtilities.media.event.JukeboxPlaybackListener;
import crabcraft.net.crabUtilities.media.item.MediaItemCodec;
import net.minecraft.SharedConstants;
import net.minecraft.world.level.block.LevelEvent;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NonNull;

/**
 * Hides the vanilla jukebox packets for blocks whose audio is supplied through
 * Simple Voice Chat.
 */
final class JukeboxPacketFilter implements PacketListener {
  private final JukeboxPlaybackListener jukeboxes;

  static AutoCloseable install(JukeboxPlaybackListener jukeboxes) {
    PacketEventsCompatibility.requireServerProtocol(SharedConstants.getProtocolVersion());
    var manager = PacketEvents.getAPI().getEventManager();
    var registration = manager.registerListener(
      new JukeboxPacketFilter(jukeboxes),
      PacketListenerPriority.HIGHEST
    );
    return () -> manager.unregisterListener(registration);
  }

  private JukeboxPacketFilter(JukeboxPlaybackListener jukeboxes) {
    this.jukeboxes = jukeboxes;
  }

  @Override
  public void onPacketSend(@NonNull PacketSendEvent event) {
    if (event.isCancelled()) return;
    boolean data = event.getPacketType() == PacketType.Play.Server.BLOCK_ENTITY_DATA;
    if (!data && event.getPacketType() != PacketType.Play.Server.EFFECT) return;
    if (data && !jukeboxes.hasCustomDiscs()) return;
    Player recipient = event.getPlayer();
    if (recipient == null) return;
    if (data) {
      var pos = new WrapperPlayServerBlockEntityData(event).getPosition();
      if (jukeboxes.muted(MediaItemCodec.playbackId(recipient.getWorld().getUID(), pos.getX(), pos.getY(), pos.getZ()))) {
        event.setCancelled(true);
      }
      return;
    }

    var effect = new WrapperPlayServerEffect(event);
    if (effect.getType() != LevelEvent.SOUND_PLAY_JUKEBOX_SONG || effect.isGlobalEvent()) return;
    // The start packet also displays the title. A later stop cannot retract it.
    event.setCancelled(true);
    var world = recipient.getWorld();
    var pos = effect.getPosition();
    if (jukeboxes.muted(MediaItemCodec.playbackId(world.getUID(), pos.getX(), pos.getY(), pos.getZ()))) return;

    // Never keep a reference to the Netty event or its buffer across ticks.
    int song = effect.getData();
    var user = event.getUser();
    jukeboxes.checkVanillaStart(world, pos.getX(), pos.getY(), pos.getZ(), song, () -> {
      if (recipient.isOnline() && recipient.getWorld() == world) {
        user.sendPacketSilently(new WrapperPlayServerEffect(LevelEvent.SOUND_PLAY_JUKEBOX_SONG, pos, song, false));
      }
    });
  }
}
