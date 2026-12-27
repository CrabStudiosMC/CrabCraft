package crabcraft.net.crabUtilities.media.audio;

import crabcraft.net.crabUtilities.media.event.JukeboxPlaylistChecks;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.JukeboxPlayable;
import net.minecraft.world.item.JukeboxSong;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.JukeboxBlockEntity;

import java.util.OptionalInt;

public final class JukeboxPlaybackRegressionTest {
  public static void main(String[] args) throws ReflectiveOperationException {
    SharedConstants.tryDetectVersion();
    Bootstrap.bootStrap();
    var sound = SoundEvent.createFixedRangeEvent(Identifier.fromNamespaceAndPath("crabutilities", "fixture"), 0f);
    var song = Holder.direct(new JukeboxSong(Holder.direct(sound), Component.empty(), 2f, 1));
    var playable = DataComponentMap.builder().set(DataComponents.JUKEBOX_PLAYABLE, new JukeboxPlayable(song)).build();
    Items.STONE.builtInRegistryHolder().bindComponents(DataComponentMap.EMPTY);
    Items.MUSIC_DISC_13.builtInRegistryHolder().bindComponents(playable);
    Items.MUSIC_DISC_CAT.builtInRegistryHolder().bindComponents(playable);
    verifyNativeClock(song);
    if (SharedConstants.getProtocolVersion() >= 778) verifyPlaylistOrder();
    new JukeboxPlaylistChecks().verify(SharedConstants.getProtocolVersion() >= 778);
  }

  private static void verifyNativeClock(Holder<JukeboxSong> song) {
    var jukebox = new JukeboxBlockEntity(BlockPos.ZERO, Blocks.JUKEBOX.defaultBlockState());
    var player = jukebox.getSongPlayer();
    JukeboxDisplay.keepPlaying(player);
    check(!player.isPlaying(), "an ejected disc was restarted");

    player.setSongWithoutPlaying(song, 18);
    JukeboxDisplay.keepPlaying(player);
    check(player.getTicksSinceSongStarted() == 18, "reset the native clock before necessary");
    player.setSongWithoutPlaying(song, 40);
    JukeboxDisplay.keepPlaying(player);
    check(player.song == song && player.getTicksSinceSongStarted() == 0,
      "the native song would end before the next custom playback check");
  }

  private static void verifyPlaylistOrder() throws ReflectiveOperationException {
    var next = JukeboxBlockEntity.class.getMethod("findNextPlaylistPosition", Container.class, int.class);
    var chest = new SimpleContainer(9);
    chest.setItem(0, new ItemStack(Items.STONE));
    check(next.invoke(null, chest, -1).equals(OptionalInt.empty()), "non-disc was playable");
    chest.setItem(2, new ItemStack(Items.MUSIC_DISC_13));
    chest.setItem(6, new ItemStack(Items.MUSIC_DISC_CAT));
    check(next.invoke(null, chest, -1).equals(OptionalInt.of(2)), "wrong first slot");
    check(next.invoke(null, chest, 2).equals(OptionalInt.of(6)), "missed the next occupied slot");
    check(next.invoke(null, chest, 6).equals(OptionalInt.of(2)), "playlist did not wrap");
  }

  private static void check(boolean condition, String message) {
    if (!condition) throw new AssertionError(message);
  }
}
