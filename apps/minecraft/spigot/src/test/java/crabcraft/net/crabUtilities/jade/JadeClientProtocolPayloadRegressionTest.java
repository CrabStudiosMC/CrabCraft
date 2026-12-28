package crabcraft.net.crabUtilities.jade;

import crabcraft.net.crabUtilities.jade.protocol.JadeProtocol;
import crabcraft.net.crabUtilities.jade.protocol.accessor.BlockAccessor;
import crabcraft.net.crabUtilities.jade.protocol.accessor.EntityAccessor;
import crabcraft.net.crabUtilities.jade.protocol.provider.StreamServerDataProvider;
import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.LinkedHashSet;

final class JadeClientProtocolPayloadRegressionTest {

    public static void main(String[] args) throws ReflectiveOperationException {
        check(JadeBootstrap.decodeClientProtocol(new byte[]{0, 0, 3, 8}) == 776,
                "the proxy's 26.2 protocol payload was decoded incorrectly");
        check(JadeBootstrap.decodeClientProtocol(new byte[]{0, 0, 3, 9}) == 777,
                "the proxy's 26.3 protocol payload was decoded incorrectly");
        check(JadeBootstrap.decodeClientProtocol(new byte[]{0, 0, 3, 10}) == 778,
                "the proxy's 26.4 protocol payload was decoded incorrectly");
        check(JadeBootstrap.decodeClientProtocol(new byte[]{0, 0, 3, 11}) == 779,
                "the proxy's 26.4.1 protocol payload was decoded incorrectly");
        check(JadeBootstrap.decodeClientProtocol(new byte[]{0, 0, 3}) == -1,
                "a truncated client protocol payload was accepted");
        check(JadeBootstrap.decodeClientProtocol(new byte[]{0, 0, 0, 0}) == -1,
                "an invalid client protocol was accepted");
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        int server = JadeProtocol.getServerProtocol();
        check(server == SharedConstants.getProtocolVersion(), "wrong native Jade protocol");
        blockRequestRoundTrips(ItemStack.EMPTY);

        // Exercise a 26.4 item and the new split_lines bit before the trailing request NBT.
        var crystal = BuiltInRegistries.ITEM.get(Identifier.withDefaultNamespace(server >= 778 ? "ice_crystal" : "diamond")).orElseThrow();
        crystal.bindComponents(DataComponentMap.EMPTY);
        var stack = new ItemStack(crystal, 2);
        TooltipDisplay tooltip = server >= 778
                ? TooltipDisplay.class.getConstructor(boolean.class, boolean.class, java.util.SequencedSet.class)
                    .newInstance(true, false, new LinkedHashSet<>())
                : TooltipDisplay.class.getConstructor(boolean.class, java.util.SequencedSet.class)
                    .newInstance(true, new LinkedHashSet<>());
        stack.set(DataComponents.TOOLTIP_DISPLAY, tooltip);
        blockRequestRoundTrips(stack);
        var hover = new HoverEvent.ShowItem(new ItemStackTemplate(crystal.value()));
        var name = Component.literal("Ice ").append(Component.literal("crystal")
                .withStyle(style -> style.withBold(true).withHoverEvent(hover)));
        check(StreamServerDataProvider.nameForProtocol(name, server) == name, "native name lost its hover item");
        var translated = StreamServerDataProvider.nameForProtocol(name, server == 779 ? 777 : 779);
        check(translated.getString().equals("Ice crystal") && translated.getSiblings().getLast().getStyle().isBold()
                        && translated.getSiblings().stream().noneMatch(part -> part.getStyle().getHoverEvent() != null),
                "translated name must retain visible styling without unsupported hover items");
        entityRequestMatchesJade();
    }

    private static void blockRequestRoundTrips(ItemStack stack) {
        BlockPos position = new BlockPos(-12, 64, 30);
        Vec3 location = new Vec3(-11.75, 64.5, 30.25);
        BlockHitResult hit = new BlockHitResult(location, Direction.WEST, position, true, true);
        CompoundTag extra = new CompoundTag();
        extra.putBoolean("probe", true);
        var request = new BlockAccessor.SyncData(true, hit, stack, extra);
        var registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
        try {
            if (JadeProtocol.getServerProtocol() == 777 && !stack.isEmpty()) {
                // The 26.3 server encoder requires a running server for its item sanitizer.
                // Build the client request using its registry and individual component codecs.
                buffer.writeBoolean(true);
                BlockHitResult.STREAM_CODEC.encode(buffer, hit);
                buffer.writeVarInt(stack.getCount());
                Item.STREAM_CODEC.encode(buffer, stack.typeHolder());
                buffer.writeVarInt(1); // Added components
                buffer.writeVarInt(0); // Removed components
                DataComponentType.STREAM_CODEC.encode(buffer, DataComponents.TOOLTIP_DISPLAY);
                DataComponents.TOOLTIP_DISPLAY.streamCodec().encode(buffer, stack.get(DataComponents.TOOLTIP_DISPLAY));
                ByteBufCodecs.COMPOUND_TAG.encode(buffer, extra);
            } else {
                BlockAccessor.SyncData.STREAM_CODEC.encode(buffer, request);
            }
            check(BlockAccessor.SyncData.canDecode(buffer, JadeProtocol.getServerProtocol()), "the native block request was rejected");
            check(BlockAccessor.SyncData.canDecode(buffer, JadeProtocol.getServerProtocol() == 779 ? 777 : 779) == stack.isEmpty(),
                    "only empty block representations are safe with translated registries");
            check(buffer.readerIndex() == 0, "the block compatibility check consumed request bytes");
            var decoded = BlockAccessor.SyncData.STREAM_CODEC.decode(buffer);
            check(decoded.showDetails(), "the block request lost its detail flag");
            check(decoded.hit().getBlockPos().equals(position), "the block request lost its position");
            check(decoded.hit().getLocation().equals(location), "the block request lost its hit location");
            check(decoded.hit().getDirection() == Direction.WEST, "the block request lost its hit face");
            check(decoded.hit().isInside() && decoded.hit().isWorldBorderHit(),
                    "the block request lost its hit flags");
            check(ItemStack.matches(decoded.serversideRep(), stack) && decoded.data().equals(extra),
                    "the block request misread data following the hit result");
            check(!buffer.isReadable(), "the block request left trailing bytes");
        } finally {
            buffer.release();
        }
    }

    private static void entityRequestMatchesJade() {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            // Jade 26.4 sends the entity ID and part index as VarInts and the hit as three floats.
            buffer.writeBoolean(true);
            buffer.writeVarInt(300);
            buffer.writeVarInt(-1);
            Vec3 hit = new Vec3(-12.5, 64.75, 30.25);
            buffer.writeVector3f(hit.toVector3f());
            CompoundTag extra = new CompoundTag();
            extra.putBoolean("SortItems", true);
            buffer.writeNbt(extra);

            var decoded = EntityAccessor.SyncData.STREAM_CODEC.decode(buffer);
            check(decoded.showDetails() && decoded.id() == 300 && decoded.partIndex() == -1,
                    "the entity request lost its target");
            check(decoded.hitVec().equals(hit) && decoded.data().equals(extra),
                    "the entity request misread its hit vector or NBT");
            check(!buffer.isReadable(), "the entity request left trailing bytes");
        } finally {
            buffer.release();
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
