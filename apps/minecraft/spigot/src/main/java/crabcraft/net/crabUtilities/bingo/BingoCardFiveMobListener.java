package crabcraft.net.crabUtilities.bingo;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Equippable;
import io.papermc.paper.event.player.PlayerNameEntityEvent;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.IntSupplier;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Hoglin;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.Panda;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zoglin;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.event.entity.ItemMergeEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** Event-driven detectors for the mob-interaction tasks on Bingo #5. */
public final class BingoCardFiveMobListener extends BingoCardFiveAttribution {
    private static final long MAX_DROPPED_ITEM_AGE_MILLIS = 10L * 60 * 1_000;
    private static final double HEALTH_EPSILON = 1.0e-7;

    private final MarkerKeys hoglinKeys = new MarkerKeys("hoglin", "named_at");
    private final MarkerKeys helmetKeys = new MarkerKeys("helmet", "dropped_at");
    private final MarkerKeys cakeKeys = new MarkerKeys("cake", "dropped_at");
    private final Map<UUID, DroppedHelmet> droppedHelmets = new LinkedHashMap<>();
    private final Map<UUID, PersistentMarker> droppedCakes = new LinkedHashMap<>();

    public BingoCardFiveMobListener(
            JavaPlugin plugin,
            BiPredicate<Player, BingoTask> tracking,
            BiConsumer<Player, BingoTask> completion,
            IntSupplier activeCardId) {
        super(plugin, tracking, completion, activeCardId);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHelmetDropped(PlayerDropItemEvent event) {
        ItemStack item = event.getItemDrop().getItemStack();
        Player player = event.getPlayer();
        if (!isHeadgear(item)
                || !tracking.test(player, BingoTask.MOB_EQUIPS_DROPPED_HELMET)) {
            return;
        }

        PersistentMarker marker = helmetKeys.mark(event.getItemDrop(), player);
        if (marker == null) return;
        pruneDroppedHelmets(marker.timestamp());
        putBounded(
                droppedHelmets,
                event.getItemDrop().getUniqueId(),
                new DroppedHelmet(marker, item.asOne()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCakeDropped(PlayerDropItemEvent event) {
        ItemStack item = event.getItemDrop().getItemStack();
        Player player = event.getPlayer();
        if (!isEligibleDroppedPandaCake(
                        item.getType(),
                        Tag.ITEMS_PANDA_EATS_FROM_GROUND.isTagged(item.getType()))
                || !tracking.test(player, BingoTask.FEED_PANDA_CAKE)) {
            return;
        }

        PersistentMarker marker = cakeKeys.mark(event.getItemDrop(), player);
        if (marker == null) return;
        pruneDroppedCakes(marker.timestamp());
        putBounded(
                droppedCakes,
                event.getItemDrop().getUniqueId(),
                marker);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onItemPickedUp(EntityPickupItemEvent event) {
        UUID itemId = event.getItem().getUniqueId();
        PersistentMarker cake = droppedCakes.remove(itemId);
        if (cake == null) cake = cakeKeys.read(event.getItem());
        cakeKeys.clear(event.getItem());
        if (cake != null && event.getEntity() instanceof Panda panda) {
            confirmPandaAcceptedCake(panda, cake);
        }

        DroppedHelmet dropped = droppedHelmets.remove(itemId);
        if (dropped == null) {
            PersistentMarker marker = helmetKeys.read(event.getItem());
            if (marker != null) {
                dropped = new DroppedHelmet(marker, event.getItem().getItemStack().asOne());
            }
        }
        helmetKeys.clear(event.getItem());
        if (dropped == null || !(event.getEntity() instanceof Enemy enemy)) return;

        EntityEquipment equipment = enemy.getEquipment();
        ItemStack previousHelmet = equipment.getItem(EquipmentSlot.HEAD).clone();
        UUID enemyId = enemy.getUniqueId();
        DroppedHelmet acceptedDrop = dropped;
        Bukkit.getScheduler().runTask(
                plugin,
                () -> confirmHelmetEquipped(enemyId, previousHelmet, acceptedDrop));
    }

    private void confirmHelmetEquipped(
            UUID enemyId, ItemStack previousHelmet, DroppedHelmet dropped) {
        Entity entity = Bukkit.getEntity(enemyId);
        Player player = Bukkit.getPlayer(dropped.marker().playerId());
        if (!(entity instanceof Enemy enemy)
                || !enemy.isValid()
                || enemy.isDead()
                || player == null
                || !markerIsCurrent(
                        dropped.marker(),
                        System.currentTimeMillis(),
                        MAX_DROPPED_ITEM_AGE_MILLIS)
                || !tracking.test(player, BingoTask.MOB_EQUIPS_DROPPED_HELMET)) {
            return;
        }

        ItemStack equipped = enemy.getEquipment().getItem(EquipmentSlot.HEAD);
        if (equipped.isSimilar(dropped.item())
                && !previousHelmet.isSimilar(equipped)) {
            completion.accept(player, BingoTask.MOB_EQUIPS_DROPPED_HELMET);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMobInteracted(PlayerInteractEntityEvent event) {
        if (event.getRightClicked() instanceof IronGolem golem) {
            beginGolemRepairAttempt(event, golem);
        }
    }

    private void confirmPandaAcceptedCake(Panda panda, PersistentMarker cake) {
        Player player = Bukkit.getPlayer(cake.playerId());
        if (player != null
                && panda.isValid()
                && !panda.isDead()
                && markerIsCurrent(
                        cake,
                        System.currentTimeMillis(),
                        MAX_DROPPED_ITEM_AGE_MILLIS)
                && tracking.test(player, BingoTask.FEED_PANDA_CAKE)) {
            completion.accept(player, BingoTask.FEED_PANDA_CAKE);
        }
    }

    private void beginGolemRepairAttempt(PlayerInteractEntityEvent event, IronGolem golem) {
        Player player = event.getPlayer();
        ItemStack item = player.getInventory().getItem(event.getHand());
        AttributeInstance maxHealth = golem.getAttribute(Attribute.MAX_HEALTH);
        if (maxHealth == null
                || !canStartGolemRepair(
                        item == null ? null : item.getType(),
                        golem.getHealth(),
                        maxHealth.getValue())
                || !tracking.test(player, BingoTask.REPAIR_IRON_GOLEM)) {
            return;
        }

        UUID playerId = player.getUniqueId();
        UUID golemId = golem.getUniqueId();
        double previousHealth = golem.getHealth();
        AttemptToken token = attemptToken(playerId);
        Bukkit.getScheduler().runTask(
                plugin,
                () -> confirmGolemRepaired(playerId, golemId, previousHealth, token));
    }

    private void confirmGolemRepaired(
            UUID playerId, UUID golemId, double previousHealth, AttemptToken token) {
        Player player = Bukkit.getPlayer(playerId);
        Entity entity = Bukkit.getEntity(golemId);
        if (player != null
                && entity instanceof IronGolem golem
                && golem.isValid()
                && !golem.isDead()
                && healthIncreased(previousHealth, golem.getHealth())
                && isCurrent(playerId, token)
                && tracking.test(player, BingoTask.REPAIR_IRON_GOLEM)) {
            completion.accept(player, BingoTask.REPAIR_IRON_GOLEM);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHoglinNamed(PlayerNameEntityEvent event) {
        if (!(event.getEntity() instanceof Hoglin hoglin) || event.getName() == null) return;

        Player player = event.getPlayer();
        if (!tracking.test(player, BingoTask.NAME_HOGLIN_ZOGLIN)) return;

        hoglinKeys.mark(hoglin, player);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHoglinTransformed(EntityTransformEvent event) {
        if (event.getTransformReason() != EntityTransformEvent.TransformReason.PIGLIN_ZOMBIFIED
                || !(event.getEntity() instanceof Hoglin hoglin)
                || !(event.getTransformedEntity() instanceof Zoglin)) {
            return;
        }

        PersistentMarker marker = hoglinKeys.read(hoglin);
        if (!markerIsCurrent(marker)) {
            return;
        }
        hoglinKeys.clear(hoglin);

        Player player = Bukkit.getPlayer(marker.playerId());
        if (player != null && tracking.test(player, BingoTask.NAME_HOGLIN_ZOGLIN)) {
            completion.accept(player, BingoTask.NAME_HOGLIN_ZOGLIN);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onItemMerged(ItemMergeEvent event) {
        // A merge makes it impossible to prove which physical item was equipped.
        droppedHelmets.remove(event.getEntity().getUniqueId());
        droppedHelmets.remove(event.getTarget().getUniqueId());
        droppedCakes.remove(event.getEntity().getUniqueId());
        droppedCakes.remove(event.getTarget().getUniqueId());
        clearDroppedItemMarkers(event.getEntity());
        clearDroppedItemMarkers(event.getTarget());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryPickedUp(InventoryPickupItemEvent event) {
        droppedHelmets.remove(event.getItem().getUniqueId());
        droppedCakes.remove(event.getItem().getUniqueId());
        clearDroppedItemMarkers(event.getItem());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntityRemoved(EntityRemoveEvent event) {
        droppedHelmets.remove(event.getEntity().getUniqueId());
        droppedCakes.remove(event.getEntity().getUniqueId());
    }

    @Override
    public void resetPlayer(UUID playerId) {
        super.resetPlayer(playerId);
        droppedHelmets.entrySet().removeIf(entry -> {
            if (!entry.getValue().marker().playerId().equals(playerId)) return false;
            clearDroppedItemMarkers(Bukkit.getEntity(entry.getKey()));
            return true;
        });
        droppedCakes.entrySet().removeIf(entry -> {
            if (!entry.getValue().playerId().equals(playerId)) return false;
            clearDroppedItemMarkers(Bukkit.getEntity(entry.getKey()));
            return true;
        });
    }

    @Override
    public void clear() {
        super.clear();
        droppedHelmets.clear();
        droppedCakes.clear();
    }

    static boolean isHeadgear(ItemStack item) {
        if (item == null || item.isEmpty()) return false;
        Equippable equippable = item.getData(DataComponentTypes.EQUIPPABLE);
        return equippable != null && equippable.slot() == EquipmentSlot.HEAD;
    }

    static boolean isEligibleDroppedPandaCake(Material itemType, boolean pandaGroundFood) {
        return itemType == Material.CAKE && pandaGroundFood;
    }

    static boolean canStartGolemRepair(
            Material itemType, double currentHealth, double maximumHealth) {
        return itemType == Material.IRON_INGOT
                && currentHealth + HEALTH_EPSILON < maximumHealth;
    }

    static boolean healthIncreased(double previousHealth, double currentHealth) {
        return currentHealth > previousHealth + HEALTH_EPSILON;
    }

    private void clearDroppedItemMarkers(Entity entity) {
        if (entity == null) return;
        helmetKeys.clear(entity);
        cakeKeys.clear(entity);
    }

    private void pruneDroppedHelmets(long now) {
        droppedHelmets.values().removeIf(drop ->
                !markerIsCurrent(drop.marker(), now, MAX_DROPPED_ITEM_AGE_MILLIS));
    }

    private void pruneDroppedCakes(long now) {
        droppedCakes.values().removeIf(drop ->
                !markerIsCurrent(drop, now, MAX_DROPPED_ITEM_AGE_MILLIS));
    }

    private record DroppedHelmet(PersistentMarker marker, ItemStack item) {}
}
