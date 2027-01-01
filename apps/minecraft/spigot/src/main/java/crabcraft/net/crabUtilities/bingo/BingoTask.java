package crabcraft.net.crabUtilities.bingo;

import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Lowercase enum names are deployed task IDs. Renaming one requires a data migration. */
public enum BingoTask {
    GROW_TREE_IN_NETHER(
            "Grow a tree in the Nether.",
            "Use bone meal to grow a sapling or fungus while you are in the Nether."),
    PLAY_FIVE_GOAT_HORNS(
            "Play five different goat horn types.",
            "Successfully play five distinct goat horn instruments after this card starts."),
    CONNECT_ALL_ORE_TYPES(
            "Place all 10 ore families plus Ancient Debris together (normal/deepslate count as one).",
            "Place coal, copper, iron, gold, redstone, lapis, diamond, emerald, Nether gold, Nether quartz and Ancient Debris. Every block must be placed by you after the card starts and touch the cluster by a face. Stone and deepslate variants count as the same ore family and do not count twice."),
    ACTIVATE_TOTEM(
            "Activate a Totem of Undying.",
            "Survive fatal damage by holding the totem in either hand."),
    BREED_MULE(
            "Breed a horse and donkey to produce a mule.",
            "You must be the breeder credited when a horse and donkey produce the mule."),
    KILL_HOSTILE_WITH_ANVIL(
            "Kill a hostile mob with a falling anvil.",
            "Place the anvil yourself and let its falling-block damage deal the final blow."),
    TWO_CREEPERS_ONE_BOAT(
            "Place a boat and get two creepers into it.",
            "You receive credit as the player who placed the boat after the card starts; it must then carry two creepers at the same time."),
    IGNITE_CAMPFIRE_FROM_DISTANCE(
            "Light a campfire with a flaming projectile from at least 10 blocks away.",
            "The projectile must be launched by you while on fire and travel at least ten blocks before lighting the campfire."),
    BREED_SNIFFERS_COLLECT_EGG(
            "Breed two Sniffers and collect their Sniffer Egg.",
            "Breed the Sniffers yourself, then personally pick up the egg they produce."),
    CURE_ZOMBIE_VILLAGER(
            "Cure a zombie villager.",
            "You must be the player recorded by Minecraft as starting the successful cure."),
    GAIN_AXOLOTL_REGENERATION(
            "Gain Regeneration from an axolotl.",
            "Receive the Regeneration effect whose Paper event cause is an axolotl."),
    EQUIP_PIGLIN_BRUTE_AXE(
            "Give a Piglin Brute an enchanted golden axe to equip.",
            "Drop an enchanted golden axe that a Piglin Brute chooses to pick up and equip."),
    KILL_HOSTILE_FROM_CAMEL(
            "Kill a hostile mob while riding a camel.",
            "You must still be mounted on the camel when your hostile-mob kill is recorded."),
    DUPLICATE_ALLAY(
            "Give a dancing Allay an Amethyst Shard to duplicate it.",
            "Use the shard on an Allay that is dancing beside a playing jukebox and is ready to duplicate."),
    COLLAPSE_SCAFFOLDING_TOWER(
            "Build a 64-block Scaffolding tower and break its base.",
            "All 64 vertical scaffolding blocks must have been placed by you after the card starts."),
    BREED_TRUSTING_FOX(
            "Breed foxes to gain a cub's trust.",
            "You must breed the two foxes and be recorded as a trusted player on their cub."),
    SHEAR_BOGGED(
            "Shear a Bogged.",
            "Use shears yourself on a Bogged that has not already been sheared."),
    RING_BELL_PROJECTILE(
            "Ring a bell with a projectile fired from at least 10 blocks away.",
            "Launch the projectile yourself and make it actually ring the bell after travelling at least ten blocks."),
    BERRY_BUSH_KILL(
            "Plant a sweet berry bush that kills a hostile mob.",
            "Plant the bush after the card starts; the hostile mob must die from damage dealt by that exact bush."),
    DRY_SPONGE_NETHER(
            "Dry a wet sponge by placing it in the Nether.",
            "Place the wet sponge yourself in the Nether and let it convert into a dry sponge."),
    FIVE_PARROTS_DANCE(
            "Play a jukebox to make all five parrot colours dance together.",
            "Start the jukebox yourself while one dancing parrot of every colour is beside it."),
    DETONATE_TNT_MINECART(
            "Detonate a TNT minecart by lighting fire beneath it with flint and steel or a fire charge.",
            "Create the fire yourself, let the TNT minecart enter that exact fire, and wait for the minecart to explode."),
    TARGET_OPENS_DOOR(
            "Shoot a target block from at least 10 blocks away to open an adjacent door.",
            "Fire the arrow yourself; it must travel at least ten blocks, hit the target, and power a directly adjacent door open."),
    COLLECT_TURTLE_SCUTE(
            "Pick up a scute shed by a maturing turtle.",
            "Pick up the Turtle Scute item produced when a baby turtle grows into an adult."),
    SHELF_HOTBAR_SWAP(
            "Use three connected powered shelves to swap your entire hotbar.",
            "Use a chain of three powered, same-facing shelves to exchange all nine shelf slots with all nine hotbar slots at once."),
    REMOVE_PIG_SADDLE(
            "Remove a pig's saddle with shears without killing it.",
            "Use shears on a living saddled pig and make the saddle drop without the pig dying."),
    EXPLORER_MAP_TRADE(
            "Buy an explorer map from a cartographer villager.",
            "Complete a cartographer trade whose result is a filled explorer map and whose cost includes a compass."),
    SELF_ARROW_TOTEM(
            "Fire an arrow, then survive that same arrow using a Totem of Undying.",
            "Your own arrow must deal the lethal hit that activates a Totem you are holding. This requires Survival and server PvP enabled."),
    EQUIP_PIGLIN_GOLD_ARMOUR(
            "Give one Piglin a full set of golden armour to equip.",
            "Drop the golden helmet, chestplate, leggings and boots yourself; the same Piglin must pick up and equip all four pieces."),
    LEASHED_BEE_STING(
            "Leash a bee and have it sting another mob.",
            "Leash the bee yourself, keep it leashed, and make it successfully sting a non-player mob."),
    CREEPER_RINGS_BELL(
            "Place a pressure plate beside a bell and let a creeper ring it.",
            "Place the pressure plate yourself; a Creeper must step on it and directly power the adjacent bell."),
    MINE_COPPER_GOLEM_STATUE(
            "Mine a copper golem statue so it drops.",
            "Break any copper golem statue variant yourself and make it produce a statue item drop. This normally requires Survival."),
    SULFUR_CUBE_TNT_IGNITE(
            "Feed TNT to a Sulfur Cube, then ignite it.",
            "Give TNT to a Sulfur Cube yourself, then personally ignite that same Sulfur Cube."),
    BREED_THIRD_COLOUR_SHEEP(
            "Breed two sheep to produce a third colour.",
            "Breed two differently coloured sheep so their lamb has a colour different from both parents."),
    UNLOCK_OMINOUS_VAULT(
            "Unlock an Ominous Vault.",
            "Use an Ominous Trial Key yourself to unlock an Ominous Vault that has not rewarded you before."),
    FOX_USES_TOTEM(
            "Give a fox a Totem of Undying and make it activate it.",
            "Drop a Totem of Undying that a fox picks up, then make that same fox survive fatal damage by activating it."),
    TAME_NAUTILUS(
            "Tame a Nautilus.",
            "Successfully tame a Nautilus yourself after this card starts."),
    JOHNNY_VINDICATOR_KILL(
            "Name a Vindicator Johnny and have it kill a hostile mob.",
            "Use a name tag to name a Vindicator Johnny, then have that same Vindicator deal the final blow to another hostile mob."),
    HOOK_GHAST(
            "Hook a Ghast with a fishing rod.",
            "Cast the fishing rod yourself and make its hook catch a Ghast."),
    WATER_BOTTLE_EXTINGUISH_THREE(
            "Extinguish three burning mobs with one splash water bottle.",
            "Throw one splash water bottle that extinguishes at least three distinct burning non-player mobs."),
    SHULKER_BULLET_DUPLICATE(
            "Use a Shulker bullet aimed at you to duplicate another Shulker.",
            "Make a Shulker bullet that was targeting you hit a different Shulker and cause it to duplicate."),
    WARM_RIDDEN_STRIDER(
            "Ride a shivering Strider into lava to warm it up.",
            "Mount a cold, shivering Strider and remain its rider as it enters lava and becomes warm."),
    RAID_BELL_REVEAL_THREE(
            "Ring a bell during a raid to reveal three raiders.",
            "Ring a bell yourself during an active raid and make at least three surviving raiders receive the glowing reveal effect."),
    PIERCING_ARROW_HIT_THREE(
            "Hit three mobs with one Piercing crossbow arrow.",
            "Fire a Piercing-enchanted crossbow arrow that damages at least three distinct non-player mobs before it stops."),
    LEASHED_FROG_FROGLIGHT(
            "Keep a Frog leashed while it creates a Froglight.",
            "Leash a Frog yourself, either by holding its lead or tying it to a fence, and keep it leashed until that same Frog eats a small Magma Cube and creates a Froglight."),
    CHARGED_CREEPER_MOB_HEAD(
            "Charge a Creeper, then use it to obtain a mob head.",
            "Charge a Creeper with lightning from your Channeling trident, then have that same Creeper explode and produce a mob head."),
    GOLDEN_DANDELION_HOGLIN(
            "Stop a baby Hoglin ageing with a Golden Dandelion.",
            "Use a Golden Dandelion yourself on a baby Hoglin so it permanently stops ageing."),
    FOUR_COPPER_TRUMPET_SOUNDS(
            "Play all four copper-trumpet sounds with Note Blocks.",
            "Personally play the copper-trumpet Note Block sound once at each of the four copper oxidation stages."),
    SULFUR_CUBE_DIAMOND_BUCKET(
            "Catch a Sulfur Cube carrying a Diamond Block in a bucket.",
            "Use an empty Bucket to catch an adult, unignited Sulfur Cube while it is carrying a Diamond Block."),
    SNOW_GOLEM_KILLS_BLAZE(
            "Build a Snow Golem and have it kill a Blaze.",
            "Build a Snow Golem yourself, then have that same golem's snowball deal the final blow to a Blaze."),
    FOUR_BY_FOUR_NETHER_PORTAL(
            "Build and light a Nether portal with a 4×4 interior.",
            "Build a Nether portal frame whose open interior is exactly four blocks wide and four blocks high, then light it yourself."),
    CROSSBOW_FIREWORK_KILL_TWO(
            "Kill two hostile mobs with one crossbow Firework.",
            "Fire a Firework Rocket from a crossbow and make that single rocket deal the final blow to two distinct hostile mobs."),
    HAPPY_GHAST_HOSTILE_BOAT(
            "Leash a Boat carrying a hostile mob to a harnessed Happy Ghast.",
            "Equip an adult Happy Ghast with a harness yourself, then personally leash a Boat carrying a hostile mob to that same ghast."),
    SPEAR_HIT_THREE(
            "Hit three mobs with one Spear charge.",
            "Use one charged Spear attack to damage three distinct non-player mobs."),
    SILVERFISH_HIDE_IN_STONE(
            "Name a Silverfish, then let it hide inside stone.",
            "Name a Silverfish yourself, then let that exact Silverfish enter a compatible stone block and turn it into an infested block."),
    TREE_WITH_BEE_NEST(
            "Use bone meal to grow a tree containing a Bee Nest.",
            "Use bone meal on a sapling and make that growth generate a tree containing a Bee Nest."),
    BROWN_MOOSHROOM_WITHER_STEW(
            "Feed a Brown Mooshroom a Wither Rose, then milk its Suspicious Stew.",
            "Feed a Wither Rose to a Brown Mooshroom yourself, then use a Bowl on that same Mooshroom to collect its Suspicious Stew."),
    PISTON_PUSH_TWELVE(
            "Use a Lever attached to a Piston to push 12 blocks.",
            "Use a Lever attached directly to a Piston and make that Piston extend while pushing the maximum load of 12 blocks."),
    ENDER_PEARL_TELEPORT_HUNDRED(
            "Teleport 100+ horizontal blocks with one Ender Pearl.",
            "Use one Ender Pearl to teleport at least 100 blocks horizontally from where you started. Vertical distance does not count."),
    REFLECTED_BREEZE_WIND_CHARGE(
            "Kill a Breeze with its own deflected Wind Charge.",
            "Deflect a Breeze's Wind Charge yourself and make that reflected projectile deal the final blow to the Breeze that fired it."),
    PROJECTILE_SMASH_FILLED_POT(
            "Smash a filled Decorated Pot with a projectile fired from 10+ blocks.",
            "Fire a projectile that travels at least ten blocks before smashing a Decorated Pot that contains an item."),
    CURE_POISON_HONEY_BOTTLE(
            "Cure Poison by drinking a Honey Bottle.",
            "Drink a Honey Bottle while poisoned and remove the Poison effect."),
    FREEZE_SKELETON_STRAY(
            "Freeze a Skeleton into a Stray using Powder Snow you placed.",
            "Place the Powder Snow yourself, then keep a Skeleton in it until it becomes a Stray. Any leather armour prevents the conversion."),
    SCULK_CATALYST_PLAYER_KILL(
            "Kill a hostile mob beside a Sculk Catalyst to spread Sculk.",
            "Personally kill a hostile mob close enough to a Sculk Catalyst for its experience to make that catalyst spread Sculk."),
    BUILD_TEN_TALL_DRIPLEAF(
            "Build a 10-block-tall Big Dripleaf.",
            "Place or grow every block in one vertical column of at least ten Big Dripleaf stems and leaves after the card starts."),
    MOB_EQUIPS_DROPPED_HELMET(
            "Drop a helmet that a hostile mob equips.",
            "Drop a wearable helmet, mob head or carved pumpkin yourself and have a hostile mob pick up and equip that exact item."),
    CLEAN_BANNER_PATTERN(
            "Clean a pattern off a Banner.",
            "Use a water-filled Cauldron to remove at least one pattern from a Banner you are holding."),
    FEED_PANDA_CAKE(
            "Feed a Panda a Cake.",
            "Drop a Cake yourself and have a Panda pick up and eat that exact dropped item."),
    REMOVE_ENCHANTMENT_GRINDSTONE(
            "Remove an enchantment with a Grindstone.",
            "Take a Grindstone result that removes at least one non-curse enchantment from an input item."),
    NAME_HOGLIN_ZOGLIN(
            "Name a Hoglin, then convert it into a Zoglin.",
            "Name a Hoglin yourself, move that exact Hoglin out of the Nether and wait for it to convert into a Zoglin."),
    LODESTONE_COMPASS(
            "Make a Compass point to a Lodestone.",
            "Use a Compass on a Lodestone yourself so that the Compass becomes bound to that block."),
    ENDERMAN_KILLED_BY_ENDERMITES_ONLY(
            "Name an Enderman, then have only Endermites kill it.",
            "Name an Enderman yourself; from then until it dies, every source of damage must be an Endermite and an Endermite must deal the final blow."),
    FILL_CHISELED_BOOKSHELF_ENCHANTED(
            "Fill a Chiseled Bookshelf with Enchanted Books.",
            "Insert the final Enchanted Book yourself so that all six slots of one Chiseled Bookshelf contain Enchanted Books."),
    DISARM_PILLAGER(
            "Disarm a Pillager by making it break its Crossbow.",
            "Keep a Pillager targeting you until a shot uses up its Crossbow and leaves that Pillager unarmed."),
    HATCH_THROWN_CHICKEN(
            "Hatch a Chicken from an Egg you throw.",
            "Throw an Egg yourself and have that exact Egg hatch at least one Chicken."),
    SNOW_EVERY_HEIGHT(
            "Place every height of Snow next to each other.",
            "After the card starts, place a connected set of eight Snow layers whose thicknesses cover every value from one through eight."),
    REPAIR_IRON_GOLEM(
            "Repair a damaged Iron Golem.",
            "Use an Iron Ingot yourself to restore health to an Iron Golem that was already damaged."),
    POWER_FURNACE_MINECART(
            "Power a Minecart with Furnace.",
            "Use Coal or Charcoal yourself to add fuel to a Minecart with Furnace."),
    PLAYER_END_CRYSTAL_HOSTILE_KILL(
            "Kill a hostile mob with an End Crystal you placed.",
            "Place an End Crystal yourself and make that exact Crystal's explosion deal the final blow to a hostile mob."),
    WEAR_FOUR_ARMOUR_MATERIALS(
            "Wear four different armour materials at once.",
            "Simultaneously equip a helmet, chestplate, leggings and boots whose four base material families are all different."),
    HANG_FOUR_BY_FOUR_PAINTING(
            "Hang up a 4×4 Painting.",
            "Place a Painting yourself and make it resolve to artwork that is four blocks wide and four blocks high."),
    OUTLINE_HANGING_SIGN(
            "Outline text on a Hanging Sign.",
            "Use a Glow Ink Sac yourself on a Hanging Sign that contains text so its letters become outlined."),
    FILL_CAMPFIRE_FOUR_SLOTS(
            "Fill all four slots of a Campfire.",
            "Insert the fourth cooking item yourself so all four slots of one Campfire are occupied."),
    SHOOT_BUTTON_WITH_ARROW(
            "Shoot a Button with an Arrow.",
            "Fire an Arrow yourself and make that exact Arrow hit and power a wooden Button."),
    FISH_TREASURE_AND_JUNK(
            "Fish both a Treasure and Junk item.",
            "Personally catch at least one item from Minecraft's fishing treasure category and one from its junk category after the card starts."),
    CARPET_LLAMA(
            "Put a Carpet on a Llama.",
            "Equip a Carpet onto a living Llama yourself, either directly or through its inventory."),
    ENCHANT_FIVE_ITEMS(
            "Enchant five different items using an Enchanting Table.",
            "Successfully enchant five distinct base item types at an Enchanting Table after the card starts."),
    THROW_MENDING_BOOK_IN_LAVA(
            "Throw a Mending Book into Lava.",
            "Drop an Enchanted Book containing Mending yourself and let that exact dropped item be destroyed by Lava."),
    STUN_RAVAGER(
            "Stun a Ravager with a Shield.",
            "Block a Ravager's attack with a Shield and make that Ravager enter its stunned state."),
    FULLY_POWER_CONDUIT(
            "Fully power a Conduit.",
            "Place the final prismarine-family frame block yourself so an active Conduit reaches its maximum 42-frame-block power."),
    POISON_BEE(
            "Poison a Bee with a potion you threw.",
            "Throw a Splash or Lingering Potion yourself and successfully apply Poison to a Bee."),
    PLACE_FISH_IN_NETHER(
            "Place a Fish in the Nether.",
            "Empty a Cod, Salmon, Pufferfish or Tropical Fish Bucket yourself while in the Nether."),
    NAMED_GHAST_OVERWORLD(
            "Name a Ghast, then send it into the Overworld.",
            "Name a regular Ghast yourself, then make that exact Ghast travel through a Nether Portal into the Overworld."),
    FILL_ENDER_CHEST(
            "Fill every slot of your Ender Chest.",
            "Insert the final item stack yourself so all 27 slots of your Ender Chest are occupied."),
    APPLY_ARMOUR_TRIM(
            "Apply an Armour Trim.",
            "Take a Smithing Table result that applies a new Armour Trim to a piece of armour."),
    FOUR_SHERD_DECORATED_POT(
            "Craft a Decorated Pot with four different Pottery Sherds.",
            "Personally craft a Decorated Pot whose four input faces use four distinct Pottery Sherd types.");

    // Task declaration order is card order. Keep each card's boundaries explicit.
    private static final List<BingoTask> CARD_ONE = List.copyOf(EnumSet.range(
            GROW_TREE_IN_NETHER, BREED_TRUSTING_FOX));
    private static final List<BingoTask> CARD_TWO = List.copyOf(EnumSet.range(
            SHEAR_BOGGED, MINE_COPPER_GOLEM_STATUE));
    private static final List<BingoTask> CARD_THREE = List.copyOf(EnumSet.range(
            SULFUR_CUBE_TNT_IGNITE, FOUR_COPPER_TRUMPET_SOUNDS));
    private static final List<BingoTask> CARD_FOUR = List.copyOf(EnumSet.range(
            SULFUR_CUBE_DIAMOND_BUCKET, SCULK_CATALYST_PLAYER_KILL));
    private static final List<BingoTask> CARD_FIVE = List.copyOf(EnumSet.range(
            BUILD_TEN_TALL_DRIPLEAF, WEAR_FOUR_ARMOUR_MATERIALS));
    private static final List<BingoTask> CARD_SIX = List.copyOf(EnumSet.range(
            HANG_FOUR_BY_FOUR_PAINTING, FOUR_SHERD_DECORATED_POT));
    private static final List<BingoTask> ALL_DEPLOYED = List.of(values());
    private static final Map<String, BingoTask> BY_ID;

    static {
        Map<String, BingoTask> tasksById = new LinkedHashMap<>();
        for (BingoTask task : values()) {
            BingoTask previous = tasksById.put(task.id, task);
            if (previous != null) {
                throw new IllegalStateException("Duplicate bingo task ID: " + task.id);
            }
        }
        BY_ID = Collections.unmodifiableMap(tasksById);
    }

    private final String id;
    private final String description;
    private final String detail;

    BingoTask(String description, String detail) {
        this.id = name().toLowerCase(Locale.ROOT);
        this.description = description;
        this.detail = detail;
    }

    public String id() {
        return id;
    }

    public String description() {
        return description;
    }

    public String detail() {
        return detail;
    }

    public static List<BingoTask> cardOne() {
        return CARD_ONE;
    }

    public static List<BingoTask> cardTwo() {
        return CARD_TWO;
    }

    public static List<BingoTask> cardThree() {
        return CARD_THREE;
    }

    public static List<BingoTask> cardFour() {
        return CARD_FOUR;
    }

    public static List<BingoTask> cardFive() {
        return CARD_FIVE;
    }

    public static List<BingoTask> cardSix() {
        return CARD_SIX;
    }

    public static List<BingoTask> allDeployed() {
        return ALL_DEPLOYED;
    }

    public static Optional<BingoTask> fromId(String id) {
        return Optional.ofNullable(BY_ID.get(id));
    }
}
