package crabcraft.net.crabUtilities.media.item;

import crabcraft.net.crabUtilities.media.MediaFeature;
import crabcraft.net.crabUtilities.media.audio.AudioEngine;
import crabcraft.net.crabUtilities.media.source.MediaSourceKind;
import crabcraft.net.crabUtilities.media.util.RemoteMediaSecurity;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.CustomModelData;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.keys.InstrumentKeys;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.MusicInstrument;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/** Applies validated playback metadata to the item in a player's main hand. */
public final class PlayableItemWriter {
  private PlayableItemWriter() {}

  @SuppressWarnings("UnstableApiUsage")
  public static void writeDisc(
    Player player,
    String source,
    String name,
    float volume,
    int range
  ) {
    MediaFeature feature = MediaFeature.get();
    if (!RemoteMediaSecurity.isValidDiscSettings(
      volume,
      range,
      feature.getMediaConfig().discs().min(),
      feature.getMediaConfig().discs().max()
    )) {
      reject(player, "error.command.invalid-settings");
      return;
    }
    if (!MediaItemCodec.isMusicDiscHeld(player)) {
      reject(player, "command.create.messages.error.not-holding-disc");
      return;
    }
    if (!hasName(player, name, "error.command.disc-name-empty")) return;

    ItemStack held = player.getInventory().getItemInMainHand();
    // A name, range or volume edit keeps the source and model already on the item.
    int model = 0;
    if (MediaItemCodec.isDisc(held) && MediaItemCodec.readDisc(held).source().equals(source)) {
      if (!canModify(player)) return;
    } else {
      MediaSourceKind kind = authorisedSource(player, source);
      if (kind == null) return;
      model = feature.getMediaConfig().rules().get(kind).model();
    }
    ItemMeta meta = MediaItemCodec.requireMeta(held);
    decorate(meta, name);
    MediaItemCodec.writeDisc(meta, source, name, volume, range);
    held.setItemMeta(meta);

    if (model != 0) {
      held.setData(DataComponentTypes.CUSTOM_MODEL_DATA,
        CustomModelData.customModelData().addFloat(model).build());
    }
    describe(player, "command.create.messages.", name, source, volume, range);
  }

  @SuppressWarnings("UnstableApiUsage")
  public static void writeHorn(Player player, String source, String name, float volume) {
    MediaFeature feature = MediaFeature.get();
    if (!RemoteMediaSecurity.isValidVolume(volume)) {
      reject(player, "error.command.invalid-settings");
      return;
    }
    if (!MediaItemCodec.isGoatHornHeld(player)) {
      reject(player, "command.horn.create.messages.error.not-holding-horn");
      return;
    }
    if (!hasName(player, name, "error.command.horn-name-empty")) return;

    ItemStack held = player.getInventory().getItemInMainHand();
    if (MediaItemCodec.isHorn(held) && MediaItemCodec.readHorn(held).source().equals(source)) {
      if (!canModify(player)) return;
    } else if (authorisedSource(player, source) == null) return;
    String originalInstrument = originalInstrument(held);
    ItemMeta meta = MediaItemCodec.requireMeta(held);
    decorate(meta, name);
    MediaItemCodec.writeHorn(meta, source, name, volume, originalInstrument);
    held.setItemMeta(meta);

    String title = shortened(name);
    float duration = Math.max(1, feature.getMediaConfig().horns().maxSeconds());
    held.setData(DataComponentTypes.INSTRUMENT, MusicInstrument.create(factory -> factory.empty()
      // Inline, zero-range event. Minecraft 26.4 removed the old registered silent sound.
      .soundEvent(sound -> sound.empty().location(Key.key(MediaItemCodec.SILENT_HORN_SOUND)).fixedRange(0f))
      .duration(duration)
      .range(16f)
      .description(Component.text(title))));

    describe(player, "command.horn.create.messages.", name, source, volume, 0);
    prewarmHorn(player, source, volume);
  }

  @SuppressWarnings("UnstableApiUsage")
  public static void clearDisc(Player player) {
    if (!canModify(player)) return;
    ItemStack held = player.getInventory().getItemInMainHand();
    if (!MediaItemCodec.isMusicDiscHeld(player) || !MediaItemCodec.isDisc(held)) {
      reject(player, "command.clear.messages.error.not-media-disc");
      return;
    }

    ItemMeta meta = MediaItemCodec.requireMeta(held);
    MediaItemCodec.clearDisc(meta);
    restoreAppearance(meta);
    held.setItemMeta(meta);
    held.resetData(DataComponentTypes.CUSTOM_MODEL_DATA);
    player.sendMessage(MediaFeature.get().getMessages().component("command.clear.messages.cleared"));
  }

  @SuppressWarnings("UnstableApiUsage")
  public static void clearHorn(Player player) {
    if (!canModify(player)) return;
    ItemStack held = player.getInventory().getItemInMainHand();
    if (!MediaItemCodec.isHorn(held)) {
      reject(player, "command.horn.clear.messages.error.not-media-horn");
      return;
    }

    String originalInstrument = MediaItemCodec.readOriginalHornInstrument(held);
    ItemMeta meta = MediaItemCodec.requireMeta(held);
    MediaItemCodec.clearHorn(meta);
    restoreAppearance(meta);
    held.setItemMeta(meta);
    held.setData(DataComponentTypes.INSTRUMENT, resolveInstrument(originalInstrument));
    player.sendMessage(MediaFeature.get().getMessages().component("command.horn.clear.messages.cleared"));
  }

  private static MediaSourceKind authorisedSource(Player player, String source) {
    if (source == null || source.isBlank()) {
      reject(player, "error.command.url-empty");
      return null;
    }
    MediaFeature feature = MediaFeature.get();
    MediaSourceKind kind = MediaSourceKind.classify(source, feature.getMediaConfig());
    if (kind == null) {
      reject(player, "error.command.unsupported-source");
      return null;
    }
    if (!RemoteMediaSecurity.canCreate(player::hasPermission, kind)) {
      reject(player, "error.command.no-permission");
      return null;
    }
    return kind;
  }

  private static boolean hasName(Player player, String name, String errorKey) {
    if (name != null && !name.isBlank()) return true;
    reject(player, errorKey);
    return false;
  }

  private static void decorate(ItemMeta meta, String name) {
    meta.displayName(Component.text(shortened(name), NamedTextColor.WHITE)
      .decoration(TextDecoration.ITALIC, false));
    meta.addItemFlags(ItemFlag.values());
  }

  private static void restoreAppearance(ItemMeta meta) {
    meta.displayName(null);
    meta.removeItemFlags(ItemFlag.values());
  }

  @SuppressWarnings("UnstableApiUsage")
  private static String originalInstrument(ItemStack horn) {
    if (MediaItemCodec.isHorn(horn)) return null;
    MusicInstrument instrument = horn.getData(DataComponentTypes.INSTRUMENT);
    if (instrument == null) return null;
    return RegistryAccess.registryAccess().getRegistry(RegistryKey.INSTRUMENT)
      .getKeyOrThrow(instrument).toString();
  }

  private static MusicInstrument resolveInstrument(String key) {
    var instruments = RegistryAccess.registryAccess().getRegistry(RegistryKey.INSTRUMENT);
    NamespacedKey namespacedKey = key != null ? NamespacedKey.fromString(key) : null;
    MusicInstrument instrument = namespacedKey != null ? instruments.get(namespacedKey) : null;
    return instrument != null ? instrument : instruments.getOrThrow(InstrumentKeys.PONDER_GOAT_HORN);
  }

  private static boolean canModify(Player player) {
    if (player.hasPermission("crabutilities.media.create")) return true;
    reject(player, "error.command.no-permission");
    return false;
  }

  private static String shortened(String name) {
    return name.length() <= 32 ? name : name.substring(0, 32) + "...";
  }

  private static void describe(Player player, String prefix, String name, String source, float volume, int range) {
    var messages = MediaFeature.get().getMessages();
    player.sendMessage(messages.component(prefix + "created"));
    player.sendMessage(messages.component(prefix + "name", name));
    player.sendMessage(messages.component(prefix + "source", source));
    int percentage = Math.round(volume * 100);
    if (percentage != 100) player.sendMessage(messages.component(prefix + "volume", percentage));
    if (range > 0) player.sendMessage(messages.component(prefix + "distance", range));
  }

  private static void prewarmHorn(Player player, String source, float itemVolume) {
    MediaFeature feature = MediaFeature.get();
    int limit = feature.getMediaConfig().horns().maxSeconds();
    float effectiveVolume = feature.getMediaConfig().horns().volume() * itemVolume;
    AudioEngine.getInstance().prewarmHornAsync(source, effectiveVolume, track -> {
      if (player.isOnline() && track != null && track.durationSeconds() != null && track.durationSeconds() > limit) {
        player.sendMessage(feature.getMessages()
          .component("command.horn.create.messages.length-warning", limit));
      }
    });
  }

  private static void reject(Player player, String messageKey) {
    player.sendMessage(MediaFeature.get().getMessages().component(messageKey));
  }
}
