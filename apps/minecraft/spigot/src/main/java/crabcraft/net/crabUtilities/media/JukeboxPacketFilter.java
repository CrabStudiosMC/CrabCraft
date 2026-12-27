package crabcraft.net.crabUtilities.media;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListener;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockEntityData;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEffect;
import crabcraft.net.crabUtilities.PacketEventsCompatibility;
import crabcraft.net.crabUtilities.media.event.JukeboxPlaybackListener;
import crabcraft.net.crabUtilities.media.item.MediaItemCodec;
import net.minecraft.SharedConstants;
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
    if (event.getPacketType() != PacketType.Play.Server.BLOCK_ENTITY_DATA
        && event.getPacketType() != PacketType.Play.Server.EFFECT) return;
    if (!jukeboxes.hasCustomDiscs()) return;
    Vector3i blockPosition = affectedJukebox(event);
    if (blockPosition == null) return;

    Player recipient = event.getPlayer();
    if (recipient == null) return;
    if (jukeboxes.muted(MediaItemCodec.playbackId(recipient.getWorld().getUID(),
        blockPosition.getX(), blockPosition.getY(), blockPosition.getZ()))) {
      event.setCancelled(true);
    }
  }

  private static Vector3i affectedJukebox(PacketSendEvent event) {
    if (event.getPacketType() == PacketType.Play.Server.BLOCK_ENTITY_DATA) {
      return new WrapperPlayServerBlockEntityData(event).getPosition();
    }

    WrapperPlayServerEffect effect = new WrapperPlayServerEffect(event);
    return effect.getType() == 1010 ? effect.getPosition() : null;
  }
}
