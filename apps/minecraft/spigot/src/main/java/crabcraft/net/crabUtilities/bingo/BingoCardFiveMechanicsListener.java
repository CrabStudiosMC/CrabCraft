package crabcraft.net.crabUtilities.bingo;

import com.destroystokyo.paper.event.player.PlayerArmorChangeEvent;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.ChiseledBookshelf;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.CauldronLevelChangeEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ChiseledBookshelfInventory;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.GrindstoneInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

/** Event-driven inventory and equipment detectors for Bingo #5. */
public final class BingoCardFiveMechanicsListener extends BingoDetector.Timed {
    public BingoCardFiveMechanicsListener(
            JavaPlugin plugin,
            BiPredicate<Player, BingoTask> tracking,
            BiConsumer<Player, BingoTask> completion) {
        super(plugin, tracking, completion);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCauldronLevelChanged(CauldronLevelChangeEvent event) {
        if (event.getReason() != CauldronLevelChangeEvent.ChangeReason.BANNER_WASH
                || !(event.getEntity() instanceof Player player)
                || !tracking.test(player, BingoTask.CLEAN_BANNER_PATTERN)) {
            return;
        }

        // Vanilla only raises BANNER_WASH when a patterned banner is successfully
        // cleaned, so the uncancelled reason is stronger than inspecting either hand
        // after the interaction has already replaced the held ItemStack.
        completion.accept(player, BingoTask.CLEAN_BANNER_PATTERN);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGrindstoneResultTaken(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)
                || !(event.getView().getTopInventory() instanceof GrindstoneInventory grindstone)
                || event.getClickedInventory() != grindstone
                || event.getSlotType() != InventoryType.SlotType.RESULT
                || !isResultTakeAction(event.getAction())
                || !tracking.test(player, BingoTask.REMOVE_ENCHANTMENT_GRINDSTONE)) {
            return;
        }

        ItemStack result = event.getCurrentItem();
        if (!removesNonCurseEnchantment(
                grindstone.getUpperItem(), grindstone.getLowerItem(), result)) {
            return;
        }

        completion.accept(player, BingoTask.REMOVE_ENCHANTMENT_GRINDSTONE);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChiseledBookshelfInteracted(PlayerInteractEvent event) {
        if (!event.getAction().isRightClick()
                || event.getHand() == null
                || event.useInteractedBlock() == Event.Result.DENY
                || event.getItem() == null
                || event.getItem().getType() != Material.ENCHANTED_BOOK) {
            return;
        }

        Block block = event.getClickedBlock();
        Player player = event.getPlayer();
        if (block == null
                || !(block.getState() instanceof ChiseledBookshelf shelf)
                || !tracking.test(player, BingoTask.FILL_CHISELED_BOOKSHELF_ENCHANTED)
                || !hasExactlyFiveEnchantedBooks(shelf.getInventory())) {
            return;
        }

        int emptySlot = onlyEmptySlot(shelf.getInventory().getStorageContents());
        Location interactionPoint = event.getInteractionPoint();
        if (emptySlot < 0
                || interactionPoint == null
                || shelf.getSlot(interactionPoint.toVector()
                                .subtract(block.getLocation().toVector()))
                        != emptySlot) {
            return;
        }

        UUID playerId = player.getUniqueId();
        AttemptToken token = attemptToken(playerId);
        BlockKey shelfKey = BlockKey.from(block);
        Bukkit.getScheduler().runTask(
                plugin,
                () -> confirmEnchantedBookshelf(playerId, shelfKey, emptySlot, token));
    }

    private void confirmEnchantedBookshelf(
            UUID playerId, BlockKey shelfKey, int insertedSlot, AttemptToken token) {
        Player player = Bukkit.getPlayer(playerId);
        World world = Bukkit.getWorld(shelfKey.worldId());
        if (player == null
                || world == null
                || !isCurrent(playerId, token)
                || !tracking.test(player, BingoTask.FILL_CHISELED_BOOKSHELF_ENCHANTED)) {
            return;
        }

        Block block = world.getBlockAt(shelfKey.x(), shelfKey.y(), shelfKey.z());
        if (block.getState() instanceof ChiseledBookshelf shelf
                && shelf.getLastInteractedSlot() == insertedSlot
                && hasSixEnchantedBooks(shelf.getInventory())) {
            completion.accept(player, BingoTask.FILL_CHISELED_BOOKSHELF_ENCHANTED);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerArmorChanged(PlayerArmorChangeEvent event) {
        Player player = event.getPlayer();
        if (!tracking.test(player, BingoTask.WEAR_FOUR_ARMOUR_MATERIALS)) return;

        UUID playerId = player.getUniqueId();
        AttemptToken token = attemptToken(playerId);
        Bukkit.getScheduler().runTask(plugin, () -> confirmFourArmorFamilies(playerId, token));
    }

    private void confirmFourArmorFamilies(UUID playerId, AttemptToken token) {
        Player player = Bukkit.getPlayer(playerId);
        if (player == null
                || !isCurrent(playerId, token)
                || !tracking.test(player, BingoTask.WEAR_FOUR_ARMOUR_MATERIALS)) {
            return;
        }

        PlayerInventory inventory = player.getInventory();
        if (hasFourDistinctArmorFamilies(
                inventory.getHelmet(),
                inventory.getChestplate(),
                inventory.getLeggings(),
                inventory.getBoots())) {
            completion.accept(player, BingoTask.WEAR_FOUR_ARMOUR_MATERIALS);
        }
    }

    static boolean isResultTakeAction(InventoryAction action) {
        return switch (action) {
            case PICKUP_ALL,
                    PICKUP_SOME,
                    PICKUP_HALF,
                    PICKUP_ONE,
                    DROP_ALL_SLOT,
                    DROP_ONE_SLOT,
                    MOVE_TO_OTHER_INVENTORY,
                    HOTBAR_MOVE_AND_READD,
                    HOTBAR_SWAP -> true;
            default -> false;
        };
    }

    static boolean removesNonCurseEnchantment(
            ItemStack upperInput, ItemStack lowerInput, ItemStack result) {
        Set<Enchantment> inputEnchantments = new HashSet<>();
        inputEnchantments.addAll(enchantments(upperInput));
        inputEnchantments.addAll(enchantments(lowerInput));
        Set<Enchantment> resultEnchantments = enchantments(result);
        return inputEnchantments.stream()
                .anyMatch(enchantment ->
                        !enchantment.isCursed() && !resultEnchantments.contains(enchantment));
    }

    private static Set<Enchantment> enchantments(ItemStack item) {
        if (isEmpty(item)) return Set.of();

        Set<Enchantment> enchantments = new HashSet<>(item.getEnchantments().keySet());
        ItemMeta meta = item.getItemMeta();
        if (meta instanceof EnchantmentStorageMeta storageMeta) {
            enchantments.addAll(storageMeta.getStoredEnchants().keySet());
        }
        return enchantments;
    }

    static boolean hasExactlyFiveEnchantedBooks(ChiseledBookshelfInventory inventory) {
        return hasEnchantedBookLayout(inventory.getStorageContents(), 5, 1);
    }

    static boolean hasSixEnchantedBooks(ChiseledBookshelfInventory inventory) {
        return hasEnchantedBookLayout(inventory.getStorageContents(), 6, 0);
    }

    static boolean hasEnchantedBookLayout(
            ItemStack[] contents, int expectedBooks, int expectedEmptySlots) {
        return hasEnchantedBookMaterialLayout(
                materialContents(contents), expectedBooks, expectedEmptySlots);
    }

    static boolean hasEnchantedBookMaterialLayout(
            Material[] contents, int expectedBooks, int expectedEmptySlots) {
        if (contents == null || contents.length != 6) return false;

        int books = 0;
        int emptySlots = 0;
        for (Material material : contents) {
            if (isAirMaterial(material)) {
                emptySlots++;
            } else if (material == Material.ENCHANTED_BOOK) {
                books++;
            } else {
                return false;
            }
        }
        return books == expectedBooks && emptySlots == expectedEmptySlots;
    }

    static int onlyEmptySlot(ItemStack[] contents) {
        return onlyEmptyMaterialSlot(materialContents(contents));
    }

    static int onlyEmptyMaterialSlot(Material[] contents) {
        if (contents == null || contents.length != 6) return -1;

        int emptySlot = -1;
        for (int slot = 0; slot < contents.length; slot++) {
            Material material = contents[slot];
            if (!isAirMaterial(material)) continue;
            if (emptySlot >= 0) return -1;
            emptySlot = slot;
        }
        return emptySlot;
    }

    static boolean hasFourDistinctArmorFamilies(
            ItemStack helmet, ItemStack chestplate, ItemStack leggings, ItemStack boots) {
        return hasFourDistinctArmorMaterialFamilies(
                materialType(helmet),
                materialType(chestplate),
                materialType(leggings),
                materialType(boots));
    }

    static boolean hasFourDistinctArmorMaterialFamilies(
            Material helmet, Material chestplate, Material leggings, Material boots) {
        ArmorFamily helmetFamily = armorFamily(helmet, EquipmentSlot.HEAD);
        ArmorFamily chestFamily = armorFamily(chestplate, EquipmentSlot.CHEST);
        ArmorFamily legFamily = armorFamily(leggings, EquipmentSlot.LEGS);
        ArmorFamily bootFamily = armorFamily(boots, EquipmentSlot.FEET);
        if (helmetFamily == null
                || chestFamily == null
                || legFamily == null
                || bootFamily == null) {
            return false;
        }
        return EnumSet.of(helmetFamily, chestFamily, legFamily, bootFamily).size() == 4;
    }

    static ArmorFamily armorFamily(Material material, EquipmentSlot expectedSlot) {
        ArmorPiece piece = ARMOR.get(material);
        return piece != null && piece.slot() == expectedSlot ? piece.family() : null;
    }

    private static Material[] materialContents(ItemStack[] contents) {
        if (contents == null) return null;
        Material[] materials = new Material[contents.length];
        for (int slot = 0; slot < contents.length; slot++) {
            materials[slot] = materialType(contents[slot]);
        }
        return materials;
    }

    private static Material materialType(ItemStack item) {
        return isEmpty(item) ? null : item.getType();
    }

    private static boolean isAirMaterial(Material material) {
        return material == null
                || material == Material.AIR
                || material == Material.CAVE_AIR
                || material == Material.VOID_AIR;
    }

    private static boolean isEmpty(ItemStack item) {
        return item == null || item.isEmpty() || item.getType().isAir();
    }

    enum ArmorFamily { LEATHER, CHAINMAIL, COPPER, IRON, GOLD, DIAMOND, NETHERITE, TURTLE }

    private record ArmorPiece(ArmorFamily family, EquipmentSlot slot) {}

    private static final Map<Material, ArmorPiece> ARMOR = new EnumMap<>(Material.class);

    static {
        addSet(ArmorFamily.LEATHER, Material.LEATHER_HELMET, Material.LEATHER_CHESTPLATE,
                Material.LEATHER_LEGGINGS, Material.LEATHER_BOOTS);
        addSet(ArmorFamily.CHAINMAIL, Material.CHAINMAIL_HELMET, Material.CHAINMAIL_CHESTPLATE,
                Material.CHAINMAIL_LEGGINGS, Material.CHAINMAIL_BOOTS);
        addSet(ArmorFamily.COPPER, Material.COPPER_HELMET, Material.COPPER_CHESTPLATE,
                Material.COPPER_LEGGINGS, Material.COPPER_BOOTS);
        addSet(ArmorFamily.IRON, Material.IRON_HELMET, Material.IRON_CHESTPLATE,
                Material.IRON_LEGGINGS, Material.IRON_BOOTS);
        addSet(ArmorFamily.GOLD, Material.GOLDEN_HELMET, Material.GOLDEN_CHESTPLATE,
                Material.GOLDEN_LEGGINGS, Material.GOLDEN_BOOTS);
        addSet(ArmorFamily.DIAMOND, Material.DIAMOND_HELMET, Material.DIAMOND_CHESTPLATE,
                Material.DIAMOND_LEGGINGS, Material.DIAMOND_BOOTS);
        addSet(ArmorFamily.NETHERITE, Material.NETHERITE_HELMET, Material.NETHERITE_CHESTPLATE,
                Material.NETHERITE_LEGGINGS, Material.NETHERITE_BOOTS);
        ARMOR.put(Material.TURTLE_HELMET, new ArmorPiece(ArmorFamily.TURTLE, EquipmentSlot.HEAD));
    }

    private static void addSet(
            ArmorFamily family, Material helmet, Material chestplate, Material leggings, Material boots) {
        ARMOR.put(helmet, new ArmorPiece(family, EquipmentSlot.HEAD));
        ARMOR.put(chestplate, new ArmorPiece(family, EquipmentSlot.CHEST));
        ARMOR.put(leggings, new ArmorPiece(family, EquipmentSlot.LEGS));
        ARMOR.put(boots, new ArmorPiece(family, EquipmentSlot.FEET));
    }
}
