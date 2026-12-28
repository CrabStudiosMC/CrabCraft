package crabcraft.net.crabUtilities.media.item;

import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Random;

public final class LegacyHornMigrationRegressionTest {
  public static void main(String[] args) throws Exception {
    SharedConstants.tryDetectVersion();
    Bootstrap.bootStrap();
    var registries = VanillaRegistries.createWorldLookup();
    BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(registries).forEach(components -> components.apply());
    var ops = RegistryOps.create(NbtOps.INSTANCE, registries);
    var horn = TagParser.parseCompoundFully("""
      {id:"minecraft:goat_horn",count:1,components:{
        "minecraft:custom_data":{PublicBukkitValues:{"customdiscs:horn_remote":"test",
          "customdiscs:horn_original_instrument":"minecraft:ponder_goat_horn"}},
        "minecraft:instrument":{sound_event:"minecraft:intentionally_empty",use_duration:7.0f,
          range:16.0f,description:"A custom horn"}}}
      """);
    var foreign = horn.copy();
    foreign.getCompound("components").orElseThrow().remove("minecraft:custom_data");
    check(LegacyHornMigration.convert(foreign) == 0, "another plugin's horn was migrated");
    var fixed = horn.copy();
    check(LegacyHornMigration.convert(fixed) == 1 && LegacyHornMigration.convert(fixed) == 0,
      "custom horn conversion should be idempotent");
    var decoded = ItemStack.CODEC.parse(ops, fixed).getOrThrow();
    check(decoded.has(DataComponents.INSTRUMENT) && decoded.has(DataComponents.CUSTOM_DATA),
      "26.4.1 failed to decode the instrument and persistent data");
    var root = Files.createTempDirectory("legacy-horns-test-");
    try {
      Path world = Files.createDirectory(root.resolve("world"));
      Path lock = Files.createFile(world.resolve("session.lock"));
      Path players = Files.createDirectories(world.resolve("players/data"));
      Path player = players.resolve("00000000-0000-0000-0000-000000000001.dat");
      var data = TagParser.parseCompoundFully("{DataVersion:5023,unrelated:1}");
      var inventory = new ListTag();
      var shulker = TagParser.parseCompoundFully("{id:'minecraft:shulker_box',components:{'minecraft:container':[{slot:0}]}}");
      shulker.getCompound("components").orElseThrow().getList("minecraft:container").orElseThrow()
        .getCompound(0).orElseThrow().put("item", horn);
      inventory.add(shulker);
      data.put("Inventory", inventory);
      var enderItems = new ListTag();
      enderItems.add(foreign);
      data.put("EnderItems", enderItems);
      NbtIo.writeCompressed(data, player);
      byte[] originalPlayer = Files.readAllBytes(player);
      // Include a recovery save both alongside a primary and without one.
      Path previous = players.resolve("00000000-0000-0000-0000-000000000001.dat_old");
      Path fallback = players.resolve("00000000-0000-0000-0000-000000000002.dat_old");
      var recovery = TagParser.parseCompoundFully("{DataVersion:5023,unrelated:2}");
      var recoveryItems = new ListTag();
      recoveryItems.add(horn);
      recovery.put("EnderItems", recoveryItems);
      NbtIo.writeCompressed(recovery, previous);
      Files.copy(previous, fallback);
      byte[] originalRecovery = Files.readAllBytes(previous);
      // Leftovers from an interrupted save or recovery can themselves be unreadable.
      String id = "deafbeef-1234-4dea-a123-0123456789ab";
      Files.createFile(players.resolve(id + "-132853116731.dat"));
      Files.writeString(players.resolve(id + "_corrupted_2026-09-25_21-14-25.dat"), "broken");
      Files.copy(previous, players.resolve("backup.dat_old"));
      Path region = Files.createDirectories(world.resolve("dimensions/minecraft/overworld/region"))
        .resolve("r.-1.2.mca");
      var position = new ChunkPos(-1, 66);
      var chunk = TagParser.parseCompoundFully("{DataVersion:5023,block_entities:[{id:'minecraft:chest'}]}");
      var chest = new ListTag();
      chest.add(horn);
      chunk.getList("block_entities").orElseThrow().getCompound(0).orElseThrow().put("Items", chest);
      try (var file = open(region); var stream = file.getChunkDataOutputStream(position)) {
        NbtIo.write(chunk, stream);
      }
      byte[] originalRegion = Files.readAllBytes(region);
      Path template = Files.createDirectories(world.resolve("generated/qa/structure/spawn")).resolve("shop.nbt");
      var structure = TagParser.parseCompoundFully("{DataVersion:5023,blocks:[{nbt:{id:'minecraft:chest'}}]}");
      structure.getList("blocks").orElseThrow().getCompound(0).orElseThrow().getCompound("nbt")
        .orElseThrow().put("Items", chest.copy());
      NbtIo.writeCompressed(structure, template);
      byte[] originalTemplate = Files.readAllBytes(template);
      Files.writeString(world.resolve("generated/qa/other.nbt"), "not a structure");
      Path entities = Files.createDirectories(region.getParent().resolveSibling("entities")).resolve("r.-1.2.mca");
      var dropped = TagParser.parseCompoundFully("{DataVersion:5023,Entities:[{id:'minecraft:item'}]}");
      dropped.getList("Entities").orElseThrow().getCompound(0).orElseThrow().put("Item", horn);
      // Exercise a real external chunk, including NBT above the network quota.
      byte[] padding = new byte[2 * 1024 * 1024];
      new Random(413).nextBytes(padding);
      dropped.putByteArray("padding", padding);
      try (var file = open(entities); var stream = file.getChunkDataOutputStream(position)) {
        NbtIo.write(dropped, stream);
      }
      Path sidecar = entities.resolveSibling("c.-1.66.mcc");
      byte[] originalSidecar = Files.readAllBytes(sidecar);
      try (var channel = FileChannel.open(lock, StandardOpenOption.WRITE); var held = channel.lock()) {
        try {
          LegacyHornMigration.scan(world, null);
          throw new AssertionError("scanned a running world");
        } catch (OverlappingFileLockException expected) { }
      }
      Path unsafe = world.resolve("replacements");
      try {
        LegacyHornMigration.scan(world, unsafe);
        throw new AssertionError("accepted an output path inside the source world");
      } catch (IOException expected) {
        check(!Files.exists(unsafe), "wrote inside the source world");
      }
      check(LegacyHornMigration.scan(world, null) == 6, "preview missed a player save, container, entity or structure");
      Path output = root.resolve("output");
      check(LegacyHornMigration.scan(world, output) == 6, "wrong staged count");
      try {
        LegacyHornMigration.scan(world, output);
        throw new AssertionError("overwrote existing staged replacements");
      } catch (FileAlreadyExistsException expected) { }
      check(!Files.exists(output.resolve("INCOMPLETE")), "successful staging left its failure marker");
      check(Arrays.equals(originalPlayer, Files.readAllBytes(player))
        && Arrays.equals(originalRecovery, Files.readAllBytes(previous))
        && Arrays.equals(originalRecovery, Files.readAllBytes(fallback))
        && Arrays.equals(originalTemplate, Files.readAllBytes(template))
        && Arrays.equals(originalSidecar, Files.readAllBytes(sidecar))
        && Arrays.equals(originalRegion, Files.readAllBytes(region)), "original world was modified");
      shulker.getCompound("components").orElseThrow().getList("minecraft:container").orElseThrow()
        .getCompound(0).orElseThrow().put("item", fixed);
      check(NbtIo.readCompressed(output.resolve(world.relativize(player)), NbtAccounter.defaultQuota()).equals(data),
        "changed unrelated player data");
      recoveryItems.set(0, fixed);
      for (Path save : new Path[] {previous, fallback}) {
        check(NbtIo.readCompressed(output.resolve(world.relativize(save)), NbtAccounter.defaultQuota()).equals(recovery),
          "incorrect replacement for recovery save " + save);
      }
      check(!Files.exists(output.resolve("players/data/00000000-0000-0000-0000-000000000002.dat")),
        "promoted a fallback save to primary");
      check(!Files.exists(output.resolve("players/data/backup.dat_old")), "rewrote an unrelated backup");
      chest.set(0, fixed);
      structure.getList("blocks").orElseThrow().getCompound(0).orElseThrow().getCompound("nbt")
        .orElseThrow().put("Items", chest);
      check(NbtIo.readCompressed(output.resolve(world.relativize(template)), NbtAccounter.defaultQuota()).equals(structure),
        "lost inventory data from a saved structure");
      try (var file = open(output.resolve(world.relativize(region)));
           var stream = file.getChunkDataInputStream(position)) {
        check(stream != null && NbtIo.read(stream).equals(chunk), "changed unrelated chunk data");
      }
      dropped.getList("Entities").orElseThrow().getCompound(0).orElseThrow().put("Item", fixed);
      try (var file = open(output.resolve(world.relativize(entities)));
           var stream = file.getChunkDataInputStream(position)) {
        check(stream != null && NbtIo.read(stream, NbtAccounter.uncompressedQuota()).equals(dropped),
          "lost external chunk data");
      }
      // A valid sibling must never hide a corrupt live save during migration.
      Path primary = players.resolve(id + ".dat");
      Path old = players.resolve(id + ".dat_old");
      Files.copy(previous, old);
      expectUnreadableSave(world, root.resolve("bad-primary"), primary);
      Files.copy(previous, primary);
      Files.delete(old);
      expectUnreadableSave(world, root.resolve("bad-fallback"), old);
      Path failed = root.resolve("failed");
      Files.write(region.resolveSibling("r.1.1.mca"), new byte[512]);
      try {
        LegacyHornMigration.scan(world, failed);
        throw new AssertionError("accepted a truncated region");
      } catch (IOException expected) {
        check(expected.getMessage().contains("Truncated") && Files.exists(failed.resolve("INCOMPLETE")),
          "missing invalid output marker after a truncated region");
      }
    } finally {
      try (var files = Files.walk(root)) {
        for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
      }
    }
  }

  private static void expectUnreadableSave(Path world, Path output, Path save) throws IOException {
    Files.writeString(save, "broken", StandardOpenOption.CREATE_NEW);
    try {
      LegacyHornMigration.scan(world, output);
      throw new AssertionError("ignored corrupt player save " + save);
    } catch (IOException expected) {
      check(expected.getMessage().contains(save.toString()) && Files.exists(output.resolve("INCOMPLETE")),
        "corrupt player save did not identify the path and mark staging incomplete: " + expected);
    } finally {
      Files.delete(save);
    }
  }

  private static RegionFile open(Path path) throws IOException {
    return new RegionFile(new RegionStorageInfo("test", Level.OVERWORLD, "migration"), path, path.getParent(), false);
  }

  private static void check(boolean condition, String message) {
    if (!condition) throw new AssertionError(message);
  }
}
