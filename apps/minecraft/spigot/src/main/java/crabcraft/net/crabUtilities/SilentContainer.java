package crabcraft.net.crabUtilities;

import io.papermc.paper.inventory.PaperInventoryCustomHolderContainer;
import net.minecraft.network.chat.Component;
import net.minecraft.stats.Stats;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.monster.Shulker;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.EnderChestBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.TrappedChestBlock;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.phys.Vec3;
import org.bukkit.craftbukkit.block.CraftBlock;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.craftbukkit.inventory.CraftInventory;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerInteractEvent;

/** Opens live storage without counting the vanished player as a lid opener or alerting piglins. */
final class SilentContainer {
    private SilentContainer() {}

    static void open(PlayerInteractEvent event) {
        var player = ((CraftPlayer) event.getPlayer()).getHandle();
        if (player.isSpectator() || player.isSecondaryUseActive()
                && (!player.getMainHandItem().isEmpty() || !player.getOffhandItem().isEmpty())) return;

        var level = player.level();
        var pos = ((CraftBlock) event.getClickedBlock()).getPosition();
        var state = level.getBlockState(pos);
        var block = state.getBlock();
        var stat = switch (block) {
            case TrappedChestBlock ignored -> Stats.TRIGGER_TRAPPED_CHEST;
            case ChestBlock ignored -> Stats.OPEN_CHEST;
            case BarrelBlock ignored -> Stats.OPEN_BARREL;
            case ShulkerBoxBlock ignored -> Stats.OPEN_SHULKER_BOX;
            case EnderChestBlock ignored -> Stats.OPEN_ENDERCHEST;
            default -> null;
        };
        if (stat == null) return;
        event.setCancelled(true);

        if (block instanceof EnderChestBlock) {
            var above = pos.above();
            if (level.getBlockState(above).isRedstoneConductor(level, above)
                    || !(level.getBlockEntity(pos) instanceof EnderChestBlockEntity chest)) return;
            // Leave the personal inventory detached from the lid, but still enforce range and removal.
            var menu = new SimpleMenuProvider((id, inventory, viewer) ->
                    new ChestMenu(MenuType.GENERIC_9x3, id, inventory, viewer.getEnderChestInventory(), 3) {
                        @Override
                        public boolean stillValid(Player viewer) {
                            return chest.stillValid(viewer);
                        }
                    }, Component.translatable("container.enderchest"));
            if (player.openMenu(menu).isPresent()) player.awardStat(stat);
            return;
        }

        var provider = state.getMenuProvider(level, pos);
        if (provider == null) return;
        if (provider instanceof ShulkerBoxBlockEntity box && box.isClosed()) {
            var lid = Shulker.getProgressDeltaAabb(1, state.getValue(ShulkerBoxBlock.FACING),
                    0, 0.5f, Vec3.atBottomCenterOf(pos));
            if (!level.noCollision(lid.deflate(1.0E-6))) return;
        }

        var menu = new SimpleMenuProvider((id, inventory, viewer) -> {
            // Let the original provider check locks, resolve double chests and unpack loot.
            var original = provider.createMenu(id, inventory, viewer);
            if (original == null) return null;
            return createMenu(id, inventory, (CraftInventory) original.getBukkitView().getTopInventory());
        }, provider.getDisplayName());
        if (player.openMenu(menu).isPresent()) player.awardStat(stat);
    }

    static AbstractContainerMenu createMenu(int id, Inventory inventory, CraftInventory top) {
        // Paper forwards inventory operations and reach checks, while startOpen/stopOpen stay local.
        var silent = new PaperInventoryCustomHolderContainer(top.getHolder(false), top.getInventory(), top.getType());
        if (top.getType() == InventoryType.SHULKER_BOX) return new ShulkerBoxMenu(id, inventory, silent);
        return top.getSize() == 54 ? ChestMenu.sixRows(id, inventory, silent) : ChestMenu.threeRows(id, inventory, silent);
    }
}
