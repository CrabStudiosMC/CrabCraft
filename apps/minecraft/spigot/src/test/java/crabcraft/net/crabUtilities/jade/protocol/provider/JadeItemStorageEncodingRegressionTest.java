package crabcraft.net.crabUtilities.jade.protocol.provider;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.injector.ChannelInjector;
import com.github.retrooper.packetevents.manager.player.PlayerManager;
import com.github.retrooper.packetevents.manager.protocol.ProtocolManager;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.netty.NettyManager;
import com.github.retrooper.packetevents.protocol.component.ComponentTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import crabcraft.net.crabUtilities.PacketEventsCompatibility;
import io.github.retrooper.packetevents.impl.netty.NettyManagerImpl;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;

import java.util.HexFormat;

final class JadeItemStorageEncodingRegressionTest {

    public static void main(String[] args) {
        check(ItemStorageProvider.selectEncoding(775, 775, false) == ItemStorageProvider.Encoding.NATIVE,
                "native clients should keep using Minecraft's item codec");
        check(ItemStorageProvider.selectEncoding(776, 775, true) == ItemStorageProvider.Encoding.VERSIONED,
                "cross-version clients should use the target-version item codec");
        check(ItemStorageProvider.selectEncoding(776, 775, false) == ItemStorageProvider.Encoding.UNAVAILABLE,
                "cross-version clients must not receive native registry IDs without a versioned codec");
        check(ItemStorageProvider.selectEncoding(775, 776, true) == ItemStorageProvider.Encoding.UNAVAILABLE,
                "older clients must not receive newer registry entries without a downgrade rewriter");
        check(ItemStorageProvider.selectEncoding(777, 775, true) == ItemStorageProvider.Encoding.UNAVAILABLE,
                "unverified multi-version jumps must not use the one-version encoder");
        check(ItemStorageProvider.selectEncoding(777, 777, true) == ItemStorageProvider.Encoding.NATIVE,
                "26.3 clients on a 26.3 server should use the native item codec");
        check(ItemStorageProvider.selectEncoding(776, 777, true) == ItemStorageProvider.Encoding.UNAVAILABLE,
                "26.2 clients must not receive 26.3 registry entries");
        check(ItemStorageProvider.selectEncoding(779, 779, false) == ItemStorageProvider.Encoding.NATIVE,
                "26.4.1 clients on Paper 26.4.1 should not need PacketEvents");
        check(ItemStorageProvider.selectEncoding(779, 779, true) == ItemStorageProvider.Encoding.NATIVE,
                "installing PacketEvents must not replace the native 26.4.1 codec");
        check(ItemStorageProvider.selectEncoding(778, 779, true) == ItemStorageProvider.Encoding.UNAVAILABLE,
                "26.4 clients must not receive unchecked 26.4.1 item data");
        check(ItemStorageProvider.selectEncoding(777, 779, true) == ItemStorageProvider.Encoding.UNAVAILABLE,
                "26.3 clients must not receive 26.4.1 registry entries");

        verifyPacketEventsCompatibility();
        PacketEvents.setAPI(new ProbeApi(ServerVersion.V_26_1, true));
        verifyDiamondEncoding(ClientVersion.V_26_1, "2a83070000");
        verifyDiamondEncoding(ClientVersion.V_26_2, "2a9e070000");
        verifyDiamondEncoding(ClientVersion.V_26_3, "2af4070000");
        verifyServerDiamondEncoding();
        verifyComponentEncoding(ClientVersion.V_26_2);
        verifyComponentEncoding(ClientVersion.V_26_3);
        verifyComponentEncoding(ClientVersion.V_26_4);
    }

    private static void verifyPacketEventsCompatibility() {
        PacketEvents.setAPI(null);
        expectUnavailable(779, "startup");
        PacketEvents.setAPI(new ProbeApi(ServerVersion.V_26_4, false));
        expectUnavailable(778, "startup");
        PacketEvents.setAPI(new ProbeApi(ServerVersion.V_26_4, true));
        PacketEventsCompatibility.requireServerProtocol(778);
        // PacketEvents 2.15.1 falls back to 26.4 even on Paper 26.4.1.
        expectUnavailable(779, "778", "779");
    }

    private static void expectUnavailable(int protocol, String... details) {
        try {
            PacketEventsCompatibility.requireServerProtocol(protocol);
            throw new AssertionError("accepted an unavailable PacketEvents API for protocol " + protocol);
        } catch (PacketEventsCompatibility.UnavailableException expected) {
            for (String detail : details) {
                check(expected.getMessage().contains(detail), "PacketEvents warning omitted " + detail);
            }
        }
    }

    private static void verifyServerDiamondEncoding() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
        try {
            // Standalone tests do not load item components from data packs.
            var diamond = BuiltInRegistries.ITEM.get(Identifier.withDefaultNamespace("diamond")).orElseThrow();
            diamond.bindComponents(DataComponentMap.EMPTY);
            var stack = new net.minecraft.world.item.ItemStack(diamond, 42);
            if (SharedConstants.getProtocolVersion() == 777) {
                // Paper 26.3 sanitizes outgoing stacks against a live server registry.
                buffer.writeVarInt(42);
                buffer.writeVarInt(BuiltInRegistries.ITEM.getId(diamond.value()));
                buffer.writeVarInt(0); // Added components
                buffer.writeVarInt(0); // Removed components
            } else {
                net.minecraft.world.item.ItemStack.OPTIONAL_STREAM_CODEC.encode(buffer, stack);
            }
            // The 26.4 and 26.4.1 diamond wire formats agree despite distinct protocol IDs.
            var version = ClientVersion.getById(SharedConstants.getProtocolVersion());
            verifyDiamondEncoding(version, HexFormat.of().formatHex(bytes(buffer)));
            var decoded = net.minecraft.world.item.ItemStack.OPTIONAL_STREAM_CODEC.decode(buffer);
            check(decoded.getItem() == diamond.value() && decoded.getCount() == 42 && !buffer.isReadable(),
                    "the native server codec did not decode the diamond stack");
        } finally {
            buffer.release();
        }
    }

    private static void verifyDiamondEncoding(ClientVersion version, String expectedHex) {
        ItemStack source = ItemStack.builder()
                .type(ItemTypes.DIAMOND)
                .amount(42)
                .version(ClientVersion.V_26_1)
                .build();
        RegistryFriendlyByteBuf buffer = buffer();
        try {
            PacketEventsItemStackEncoder.writePacketEventsStack(buffer, version, source);
            check(HexFormat.of().formatHex(bytes(buffer)).equals(expectedHex),
                    version + " encoded the wrong diamond registry ID");

            ItemStack decoded = wrapper(version, buffer).readItemStack();
            check(decoded.getType() == ItemTypes.DIAMOND && decoded.getAmount() == 42,
                    version + " did not round-trip the diamond stack");
        } finally {
            buffer.release();
        }
    }

    private static void verifyComponentEncoding(ClientVersion version) {
        ItemStack source = ItemStack.builder()
                .type(ItemTypes.DIAMOND)
                .amount(1)
                .component(ComponentTypes.DAMAGE, 7)
                .version(ClientVersion.V_26_1)
                .build();
        RegistryFriendlyByteBuf buffer = buffer();
        try {
            PacketEventsItemStackEncoder.writePacketEventsStack(buffer, version, source);
            ItemStack decoded = wrapper(version, buffer).readItemStack();
            check(decoded.getType() == ItemTypes.DIAMOND && decoded.getAmount() == 1,
                    version + " did not round-trip the component-bearing stack");
            check(decoded.getComponentOr(ComponentTypes.DAMAGE, -1) == 7,
                    version + " did not remap the stack's data components");
        } finally {
            buffer.release();
        }
    }

    private static RegistryFriendlyByteBuf buffer() {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(), (RegistryAccess) null);
    }

    private static PacketWrapper<?> wrapper(ClientVersion version, ByteBuf buffer) {
        PacketWrapper<?> wrapper = PacketWrapper.createDummyWrapper(version);
        wrapper.setBuffer(buffer);
        return wrapper;
    }

    private static byte[] bytes(ByteBuf buffer) {
        byte[] bytes = new byte[buffer.readableBytes()];
        buffer.getBytes(buffer.readerIndex(), bytes);
        return bytes;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class ProbeApi extends PacketEventsAPI<Void> {
        private final NettyManager nettyManager = new NettyManagerImpl();
        private final ServerManager serverManager;
        private final boolean initialized;

        private ProbeApi(ServerVersion version, boolean initialized) {
            this.serverManager = () -> version;
            this.initialized = initialized;
        }

        @Override public boolean isLoaded() { return true; }
        @Override public void init() { }
        @Override public boolean isInitialized() { return initialized; }
        @Override public boolean isTerminated() { return false; }
        @Override public Void getPlugin() { return null; }
        @Override public ServerManager getServerManager() { return serverManager; }
        @Override public ProtocolManager getProtocolManager() { return null; }
        @Override public PlayerManager getPlayerManager() { return null; }
        @Override public NettyManager getNettyManager() { return nettyManager; }
        @Override public ChannelInjector getInjector() { return null; }
    }
}
