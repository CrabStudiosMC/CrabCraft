package crabcraft.net.crabUtilities.jade.protocol.provider;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.chat.Style;
import net.minecraft.network.codec.StreamCodec;
import org.jetbrains.annotations.Nullable;
import crabcraft.net.crabUtilities.jade.protocol.JadeProtocol;
import crabcraft.net.crabUtilities.jade.protocol.accessor.Accessor;

import java.util.Optional;

public interface StreamServerDataProvider<T extends Accessor<?>, D> extends ServerDataProvider<T> {

    /** These streams contain raw item or effect IDs that a protocol translator cannot see inside Jade's NBT. */
    interface NativeRegistry<T extends Accessor<?>, D> extends StreamServerDataProvider<T, D> {
        @Override
        default boolean supportsProtocol(int clientProtocol) {
            return clientProtocol == JadeProtocol.getServerProtocol();
        }
    }

    @Override
    default void appendServerData(CompoundTag data, T accessor) {
        D value = streamData(accessor);
        if (value instanceof Component name) {
            Component safeName = nameForProtocol(name, JadeProtocol.getClientProtocol(accessor.getPlayer()));
            data.put(getUid().toString(), accessor.encodeAsNbt(ComponentSerialization.STREAM_CODEC, safeName));
        } else if (value != null) {
            data.put(getUid().toString(), accessor.encodeAsNbt(streamCodec(), value));
        }
    }

    static Component nameForProtocol(Component name, int protocol) {
        if (protocol == JadeProtocol.getServerProtocol()) {
            return name;
        }
        // Custom names may contain hover items or entities unknown to older
        // registries. Keep the visible text and styling, including siblings.
        var result = Component.empty();
        name.visitWithoutResult((style, text) -> {
            result.append(Component.literal(text).setStyle(style.withHoverEvent(null)));
            return Optional.empty();
        }, Style.EMPTY);
        return result;
    }

    @Nullable
    D streamData(T accessor);

    StreamCodec<RegistryFriendlyByteBuf, D> streamCodec();
}
