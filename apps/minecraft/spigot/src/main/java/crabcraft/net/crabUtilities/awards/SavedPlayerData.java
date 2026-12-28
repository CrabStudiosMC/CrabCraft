package crabcraft.net.crabUtilities.awards;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.visitors.CollectFields;
import net.minecraft.nbt.visitors.FieldSelector;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Optional;

/** Read one consistent player save, retaining only the fields used for awards. */
public record SavedPlayerData(Optional<Integer> xpLevel, Optional<CompoundTag> values, long modifiedAt) {
    private static final SavedPlayerData EMPTY = new SavedPlayerData(Optional.empty(), Optional.empty(), 0);

    public static SavedPlayerData read(Path file) {
        try {
            var attributes = Files.readAttributes(file, BasicFileAttributes.class);
            if (!attributes.isRegularFile()) return EMPTY;
            var fields = new CollectFields(new FieldSelector(IntTag.TYPE, "XpLevel"),
                    new FieldSelector(CompoundTag.TYPE, "BukkitValues"));
            NbtIo.parseCompressed(file, fields, NbtAccounter.defaultQuota());
            if (!(fields.getResult() instanceof CompoundTag root)) return EMPTY;
            return new SavedPlayerData(root.getInt("XpLevel").filter(level -> level >= 0),
                    root.getCompound("BukkitValues"), attributes.lastModifiedTime().toMillis());
        } catch (IOException | RuntimeException e) {
            return EMPTY;
        }
    }
}
