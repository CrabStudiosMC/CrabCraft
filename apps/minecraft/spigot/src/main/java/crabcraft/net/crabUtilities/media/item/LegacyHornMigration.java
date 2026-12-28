package crabcraft.net.crabUtilities.media.item;

import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Offline upgrade for the removed 26.3 sound event. Paper's player/chunk
 * converter leaves the invalid reference in place, before Bukkit can load it.
 * Only write new files, never open the source region for writing or recovery.
 */
public final class LegacyHornMigration {
  // Paper also leaves temporary <uuid>-<random>.dat and <uuid>_corrupted_<time>.dat
  // files here. Neither is a player save that PlayerDataStorage will load.
  private static final Pattern PLAYER_SAVE = Pattern.compile(
    "[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}\\.dat(?:_old)?", Pattern.CASE_INSENSITIVE);
  private static final Pattern REGION = Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.mca");
  private static final Pattern EXTERNAL = Pattern.compile("c\\.(-?\\d+)\\.(-?\\d+)\\.mcc");

  private LegacyHornMigration() {}

  public static void main(String[] args) throws IOException {
    if (args.length < 1 || args.length > 2) {
      throw new IllegalArgumentException("Usage: <stopped-world> [new-output-directory]");
    }
    // Paper redirects both streams to its log during bootstrap. Keep the
    // report and any failures visible to the operator running this CLI.
    var out = System.out;
    var err = System.err;
    try {
      SharedConstants.tryDetectVersion();
      Bootstrap.bootStrap();
    } finally {
      System.setOut(out);
      System.setErr(err);
    }
    int total = scan(Path.of(args[0]), args.length == 2 ? Path.of(args[1]) : null);
    System.out.println("Legacy custom horns: " + total
      + (args.length == 1 ? " (preview only)" : " (replacement files in " + args[1] + ")"));
  }

  static int scan(Path world, Path output) throws IOException {
    if (Files.isSymbolicLink(world)) throw new IOException("Cannot safely scan symbolic link " + world);
    Path root = world.toRealPath();
    Path players = root.resolve("players/data");
    if (!Files.isDirectory(players, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Expected a world with players/data");
    try (var channel = FileChannel.open(root.resolve("session.lock"), StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
         var lock = channel.tryLock()) {
      if (lock == null) throw new IOException("Stop the Minecraft server first");
      if (output != null) {
        output = output.toAbsolutePath().normalize();
        if (output.getParent() == null || output.getParent().toRealPath().startsWith(root)) {
          throw new IOException("Choose an output directory outside the world");
        }
        Files.createDirectory(output);
        Files.createFile(output.resolve("INCOMPLETE"));
      }
      Map<Path, List<Path>> external = indexExternalChunks(root);
      int count = 0;
      try (var paths = Files.walk(root)) {
        for (Path path : (Iterable<Path>) paths::iterator) {
          if (Files.isSymbolicLink(path)) throw new IOException("Cannot safely scan symbolic link " + path);
          if (!Files.isRegularFile(path)) continue;
          String name = path.getFileName().toString();
          Path relative = root.relativize(path);
          Path target = output == null ? null : output.resolve(relative);
          int changed;
          // Paper's PlayerDataStorage can load a .dat_old save when the primary
          // is absent or unreadable. Keep each save at its own original path.
          boolean player = path.getParent().equals(players) && PLAYER_SAVE.matcher(name).matches();
          // Structure blocks can save chests and item entities for later use.
          boolean structure = relative.getNameCount() >= 4 && relative.startsWith("generated")
            && relative.getName(2).toString().equals("structure") && name.endsWith(".nbt");
          if (player || structure) {
            CompoundTag data;
            try {
              data = NbtIo.readCompressed(path, NbtAccounter.uncompressedQuota());
            } catch (IOException | RuntimeException e) {
              throw new IOException("Unreadable " + (player ? "player save " : "structure template ") + path, e);
            }
            changed = convert(data);
            if (target != null && changed > 0) {
              Files.createDirectories(target.getParent());
              try (var stream = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW)) {
                NbtIo.writeCompressed(data, stream);
              }
            }
          } else {
            String directory = path.getParent().getFileName().toString();
            if (!directory.equals("region") && !directory.equals("entities")) continue;
            var match = REGION.matcher(name);
            if (!match.matches()) continue;
            changed = scanRegion(path, target, external.getOrDefault(path, List.of()),
              Integer.parseInt(match.group(1)), Integer.parseInt(match.group(2)));
          }
          if (changed > 0) System.out.println(relative + " (" + changed + ")");
          count += changed;
        }
      }
      if (output != null) Files.delete(output.resolve("INCOMPLETE"));
      return count;
    }
  }

  // A large survival world can have thousands of regions in a single directory.
  // Index oversized chunks once instead of listing the directory for every region.
  private static Map<Path, List<Path>> indexExternalChunks(Path root) throws IOException {
    Map<Path, List<Path>> external = new HashMap<>();
    try (var paths = Files.walk(root)) {
      for (Path path : (Iterable<Path>) paths::iterator) {
        if (Files.isSymbolicLink(path)) throw new IOException("Cannot safely scan symbolic link " + path);
        var match = EXTERNAL.matcher(path.getFileName().toString());
        if (!match.matches()) continue;
        int rx = Integer.parseInt(match.group(1)) >> 5;
        int rz = Integer.parseInt(match.group(2)) >> 5;
        Path region = path.resolveSibling("r." + rx + "." + rz + ".mca");
        external.computeIfAbsent(region, ignored -> new ArrayList<>()).add(path);
      }
    }
    return external;
  }

  private static byte[] header(Path file) throws IOException {
    try (var in = Files.newInputStream(file)) {
      byte[] header = in.readNBytes(8192);
      if (header.length != 8192) throw new IOException("Truncated region header in " + file);
      return header;
    }
  }

  private static int scanRegion(Path source, Path target, List<Path> external, int rx, int rz) throws IOException {
    // RegionFile may repair headers or pad files even during a read. Work on
    // a disposable copy, including external chunks belonging to this region.
    if (Files.size(source) == 0) return 0;
    Path scratch = Files.createTempDirectory("crab-horns-");
    try {
      Path copy = Files.copy(source, scratch.resolve(source.getFileName()));
      for (Path file : external) {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid chunk " + file);
        Files.copy(file, scratch.resolve(file.getFileName()));
      }
      byte[] originalHeader = header(source);
      int count = 0;
      RegionStorageInfo info = new RegionStorageInfo("crab-horns", Level.OVERWORLD, "migration");
      try (var region = new RegionFile(info, copy, scratch, false)) {
        if (!Arrays.equals(originalHeader, header(copy))) {
          throw new IOException("Paper attempted to repair " + source + ". Check the region before migrating.");
        }
        for (int i = 0; i < 1024; i++) {
          ChunkPos pos = new ChunkPos(rx * 32 + i % 32, rz * 32 + i / 32);
          if (!region.hasChunk(pos)) continue;
          CompoundTag chunk;
          try (var input = region.getChunkDataInputStream(pos)) {
            if (input == null) throw new IOException("Unreadable chunk " + pos + " in " + source);
            chunk = NbtIo.read(input, NbtAccounter.uncompressedQuota());
          }
          int changed = convert(chunk);
          if (changed == 0) continue;
          count += changed;
          if (target != null) {
            try (var out = region.getChunkDataOutputStream(pos)) {
              NbtIo.write(chunk, out);
            }
          }
        }
      }
      if (target != null && count > 0) {
        Files.createDirectories(target.getParent());
        try (var files = Files.newDirectoryStream(scratch)) {
          for (Path file : files) {
            if (!file.equals(copy) && !EXTERNAL.matcher(file.getFileName().toString()).matches()) {
              throw new IOException("Unexpected region recovery file for " + source);
            }
            Files.copy(file, target.resolveSibling(file.getFileName()));
          }
        }
      }
      return count;
    } finally {
      try (var files = Files.newDirectoryStream(scratch)) {
        for (Path file : files) Files.delete(file);
      }
      Files.delete(scratch);
    }
  }

  // Work directly on NBT so nested containers and unrelated/modded components
  // are preserved without decoding them against a newer item registry.
  static int convert(Tag tag) {
    int changed = 0;
    if (tag instanceof CompoundTag compound) {
      if ("minecraft:goat_horn".equals(compound.getStringOr("id", ""))) {
        var components = compound.getCompound("components");
        boolean custom = components.flatMap(c -> c.getCompound("minecraft:custom_data"))
          .flatMap(c -> c.getCompound("PublicBukkitValues"))
          .flatMap(c -> c.getString("customdiscs:horn_remote")).isPresent();
        var instrument = components.flatMap(c -> c.getCompound("minecraft:instrument")).orElse(null);
        if (custom && instrument != null
          && "minecraft:intentionally_empty".equals(instrument.getStringOr("sound_event", ""))) {
          CompoundTag sound = new CompoundTag();
          sound.putString("sound_id", MediaItemCodec.SILENT_HORN_SOUND);
          instrument.put("sound_event", sound);
          changed++;
        }
      }
      for (Tag child : compound.values()) changed += convert(child);
    } else if (tag instanceof ListTag list) {
      for (Tag child : list) changed += convert(child);
    }
    return changed;
  }
}
