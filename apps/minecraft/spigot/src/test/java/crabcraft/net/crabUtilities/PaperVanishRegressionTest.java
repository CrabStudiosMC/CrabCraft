package crabcraft.net.crabUtilities;

import com.destroystokyo.paper.entity.Pathfinder;
import com.destroystokyo.paper.event.player.PlayerPickupExperienceEvent;
import com.destroystokyo.paper.event.server.PaperServerListPingEvent;
import com.destroystokyo.paper.network.StatusClient;
import crabcraft.net.crabUtilities.vanish.VanishBridgeProtocol;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.ContainerUser;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.bukkit.Server;
import org.bukkit.advancement.Advancement;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.craftbukkit.inventory.CraftInventory;
import org.bukkit.craftbukkit.persistence.CraftPersistentDataContainer;
import org.bukkit.craftbukkit.persistence.CraftPersistentDataTypeRegistry;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityTargetEvent.TargetReason;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerAdvancementDoneEvent;
import org.bukkit.event.player.PlayerAttemptPickupItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerPickupArrowEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class PaperVanishRegressionTest {

    public static void main(String[] args) throws ReflectiveOperationException {
        pendingUntilAcknowledged();
        moderatorsAndPermissionChanges();
        listsOnlyVisiblePlayers();
        independentPluginVisibilityClaims();
        joiningViewersAndMetadataOwnership();
        staleAndInvalidMessages();
        pingCountAndPlayerPreview();
        advancementAnnouncements();
        mobTargeting();
        passiveInteractions();
        silentContainers();
    }

    private static void passiveInteractions() {
        Fixture fixture = new Fixture();
        FakePlayer target = fixture.player(UUID.randomUUID().toString().substring(0, 12));
        var player = target.player;
        var item = proxy(Item.class, (instance, method, args) -> defaultValue(method.getReturnType()));
        var arrow = proxy(AbstractArrow.class, (instance, method, args) -> defaultValue(method.getReturnType()));
        var orb = proxy(ExperienceOrb.class, (instance, method, args) -> defaultValue(method.getReturnType()));
        var block = proxy(Block.class, (instance, method, args) -> defaultValue(method.getReturnType()));
        fixture.join(target);
        for (int revision = 0; revision <= 3; revision++) {
            boolean hidden = revision < 3;
            if (revision != 0) fixture.receive(target, VanishBridgeProtocol.status(revision, hidden));
            var attempt = new PlayerAttemptPickupItemEvent(player, item, 0);
            var pickup = new EntityPickupItemEvent(player, item, 0);
            var projectile = new PlayerPickupArrowEvent(player, item, arrow);
            var experience = new PlayerPickupExperienceEvent(player, orb);
            var attraction = new EntityTargetLivingEntityEvent(orb, player, TargetReason.CLOSEST_PLAYER);
            var step = new PlayerInteractEvent(player, Action.PHYSICAL, null, block, BlockFace.UP, null);
            var dig = new PlayerInteractEvent(player, Action.LEFT_CLICK_BLOCK, null, block, BlockFace.UP);
            fixture.manager.onAttemptPickup(attempt);
            fixture.manager.onPickup(pickup);
            fixture.manager.onPickupArrow(projectile);
            fixture.manager.onPickupExperience(experience);
            fixture.manager.onTarget(attraction);
            fixture.manager.onInteract(step);
            fixture.manager.onInteract(dig);
            check(attempt.isCancelled() == hidden && attempt.getFlyAtPlayer() != hidden, "wrong pickup animation");
            check(pickup.isCancelled() == hidden && projectile.isCancelled() == hidden, "wrong item pickup state");
            check(experience.isCancelled() == hidden && attraction.isCancelled() == hidden, "wrong XP state");
            check(step.isCancelled() == hidden && !dig.isCancelled(), "physical and deliberate actions conflated");
            if (revision != 0) {
                check(player.isSilent() == hidden && player.isCollidable() != hidden
                        && player.getAffectsSpawning() != hidden && player.isSleepingIgnored() == hidden,
                        "vanish did not apply or restore player settings");
            }
        }
        player.setCollidable(false);
        fixture.receive(target, VanishBridgeProtocol.status(4, true));
        fixture.manager.onQuit(new PlayerQuitEvent(player, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));
        check(!player.isSilent() && !player.isCollidable() && player.getAffectsSpawning()
                && !player.isSleepingIgnored(), "quit did not restore pre-existing player settings");
        fixture.receive(target, VanishBridgeProtocol.status(5, true));
        // Simulate a restart with the last autosave and no quit event.
        new Fixture().join(target);
        check(!player.isSilent() && player.getPersistentDataContainer().isEmpty(), "temporary silence survived a restart");
    }

    private static void silentContainers() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(VanillaRegistries.createWorldLookup())
                .forEach(components -> components.apply());
        var inventory = new Inventory(null, new EntityEquipment());
        for (var type : List.of(InventoryType.CHEST, InventoryType.BARREL, InventoryType.SHULKER_BOX)) {
            int size = type == InventoryType.CHEST ? 54 : 27;
            var source = new SimpleContainer(size) {
                @Override public void startOpen(ContainerUser user) { throw new AssertionError("lid opened"); }
                @Override public void stopOpen(ContainerUser user) { throw new AssertionError("lid closed"); }
                @Override public boolean stillValid(net.minecraft.world.entity.player.Player player) { return false; }
            };
            var menu = SilentContainer.createMenu(1, inventory, new CraftInventory(source) {
                @Override public InventoryType getType() { return type; }
            });
            menu.startOpen();
            var slot = menu.getSlot(size - 1);
            var item = new ItemStack(Items.STONE);
            slot.set(item);
            check(source.getItem(size - 1) == item, "silent storage copied or lost an edit");
            check(!menu.stillValid(null), "silent storage ignored reach checks");
            if (type == InventoryType.SHULKER_BOX) {
                check(!slot.mayPlace(new ItemStack(Items.SHULKER_BOX)), "silent storage allowed nested shulker boxes");
            }
            menu.removed(null);
        }
    }

    private static void mobTargeting() {
        Fixture fixture = new Fixture();
        FakePlayer target = fixture.player(UUID.randomUUID().toString().substring(0, 12));
        FakePlayer other = fixture.player(UUID.randomUUID().toString().substring(0, 12));
        fixture.receive(other, VanishBridgeProtocol.status(1, false));
        Pathfinder pathfinder = proxy(Pathfinder.class, (instance, method, args) -> defaultValue(method.getReturnType()));
        for (Player chased : List.of(target.player, other.player)) {
            target.nearby.add(proxy(Mob.class, (instance, method, args) -> switch (method.getName()) {
                case "getTarget" -> chased;
                case "getPathfinder" -> pathfinder;
                case "setTarget" -> {
                    check(args[0] == null && chased == target.player, "changed another player's target");
                    fixture.operations.add("cleared");
                    yield null;
                }
                default -> defaultValue(method.getReturnType());
            }));
        }
        Mob mob = target.nearby.getFirst();
        var pending = new EntityTargetLivingEntityEvent(mob, target.player, TargetReason.CLOSEST_PLAYER);
        fixture.manager.onTarget(pending);
        check(pending.isCancelled(), "mob targeted a pending player");
        fixture.receive(target, VanishBridgeProtocol.status(1, false));
        check(!fixture.operations.contains("cleared"), "visible player lost aggro");
        fixture.receive(target, VanishBridgeProtocol.status(2, true));
        fixture.receive(target, VanishBridgeProtocol.status(2, true));
        check(fixture.operations.stream().filter("cleared"::equals).count() == 1, "expected one target reset on vanish");
        var hidden = new EntityTargetLivingEntityEvent(mob, target.player, TargetReason.TARGET_ATTACKED_ENTITY);
        fixture.manager.onTarget(hidden);
        check(hidden.isCancelled(), "mob retaliated against a vanished player");
        fixture.receive(target, VanishBridgeProtocol.status(3, false));
        var visible = new EntityTargetLivingEntityEvent(mob, target.player, TargetReason.CLOSEST_PLAYER);
        fixture.manager.onTarget(visible);
        check(!visible.isCancelled(), "mob could not target a player after unvanish");
    }

    private static void advancementAnnouncements() {
        Fixture fixture = new Fixture();
        FakePlayer target = fixture.player("Target");
        Advancement advancement = proxy(Advancement.class,
                (instance, method, args) -> defaultValue(method.getReturnType()));
        Component message = Component.text("Target has made the advancement [What Goes Around Comes Around]");
        var pending = new PlayerAdvancementDoneEvent(target.player, advancement, message);
        fixture.manager.onAdvancement(pending);
        check(pending.message() == null, "advancement revealed a pending player");

        fixture.receive(target, VanishBridgeProtocol.status(1, true));
        var hidden = new PlayerAdvancementDoneEvent(target.player, advancement, message);
        fixture.manager.onAdvancement(hidden);
        check(hidden.message() == null, "advancement revealed a vanished player");

        fixture.receive(target, VanishBridgeProtocol.status(2, false));
        var visible = new PlayerAdvancementDoneEvent(target.player, advancement, message);
        fixture.manager.onAdvancement(visible);
        check(visible.message() == message, "visible player's advancement message was changed");
    }

    private static void pendingUntilAcknowledged() {
        Fixture fixture = new Fixture();
        FakePlayer target = fixture.player("Target");
        FakePlayer normal = fixture.player("Normal");
        FakePlayer moderator = fixture.player("Moderator", "crabutilities.staffchat");
        PlayerJoinEvent join = fixture.join(target);

        check(join.joinMessage() == null, "backend join announcement was not suppressed");
        check(fixture.manager.isVanished(target.player),
                "new backend session was visible before proxy state arrived");
        check(!normal.canSee(target) && !moderator.canSee(target),
                "pending player was exposed before proxy state arrived");
        check(target.metadata.get(fixture.plugin).asBoolean(), "pending vanish metadata was missing");
        check(!target.hiddenBy.containsKey(target.id), "visibility was applied to the player themselves");

        fixture.manager.refresh();
        check(target.sent.size() == 1 && VanishBridgeProtocol.decode(target.sent.getFirst()).ready(),
                "pending session did not request authoritative proxy state");
        target.sent.clear();
        fixture.operations.clear();
        byte[] visible = VanishBridgeProtocol.status(1, false);
        fixture.receive(target, visible);

        check(!fixture.manager.isVanished(target.player),
                "visible proxy state did not clear pending vanish");
        check(normal.canSee(target) && moderator.canSee(target), "visible player remained hidden");
        check(!target.metadata.containsKey(fixture.plugin), "visible player retained vanish metadata");
        check(target.sent.size() == 1 && target.sent.getFirst() == visible,
                "acknowledgement did not preserve the exact received payload");
        check(fixture.operations.indexOf("show:Normal:Target") >= 0
                        && fixture.operations.indexOf("show:Normal:Target") < fixture.operations.indexOf("status:Target")
                        && fixture.operations.indexOf("status:Target") < fixture.operations.indexOf("send:Target"),
                "proxy state was acknowledged before visibility and status consumers were updated");
        fixture.manager.refresh();
        check(target.sent.size() == 1, "acknowledged session kept requesting proxy state");
    }

    private static void moderatorsAndPermissionChanges() {
        Fixture fixture = new Fixture();
        FakePlayer target = fixture.player("Target");
        FakePlayer normal = fixture.player("Normal");
        FakePlayer staff = fixture.player("Staff", "crabutilities.staffchat");
        FakePlayer observer = fixture.player("Observer", PaperVanishManager.SEE_PERMISSION);
        fixture.join(target);
        fixture.receive(target, VanishBridgeProtocol.status(2, true));

        check(fixture.manager.isVanished(target.player), "vanished proxy state was not applied");
        check(!normal.canSee(target) && staff.canSee(target) && observer.canSee(target),
                "vanish did not distinguish normal players and both moderator permissions");
        fixture.operations.clear();
        normal.permissions.add(PaperVanishManager.SEE_PERMISSION);
        fixture.manager.refresh();
        check(normal.canSee(target), "newly granted vanish visibility was not refreshed");
        check(fixture.operations.stream().filter("status:Target"::equals).count() == 1,
                "visibility grant did not refresh status consumers exactly once");
        fixture.operations.clear();
        fixture.manager.refresh();
        check(!fixture.operations.contains("status:Target"),
                "unchanged visibility repeatedly refreshed status consumers");
        fixture.operations.clear();
        normal.permissions.clear();
        staff.permissions.clear();
        observer.permissions.clear();
        fixture.manager.refresh();
        check(!normal.canSee(target) && !staff.canSee(target) && !observer.canSee(target),
                "revoked moderator visibility left a vanished player exposed");
        check(fixture.operations.stream().filter("status:Target"::equals).count() == 1,
                "visibility revocation did not refresh status consumers exactly once");
        fixture.operations.clear();
        fixture.manager.refresh();
        check(!fixture.operations.contains("status:Target"),
                "unchanged hidden visibility repeatedly refreshed status consumers");
    }

    private static void listsOnlyVisiblePlayers() {
        Fixture fixture = new Fixture();
        FakePlayer viewer = fixture.player("v" + UUID.randomUUID().toString().substring(0, 8), "crabutilities.vanish");
        FakePlayer hidden = fixture.player("h" + UUID.randomUUID().toString().substring(0, 8));
        fixture.player("p" + UUID.randomUUID().toString().substring(0, 8));
        fixture.receive(viewer, VanishBridgeProtocol.status(1, false));
        fixture.receive(hidden, VanishBridgeProtocol.status(1, true));
        var group = new ListCommand.Group("a", "A", 1);
        var other = new ListCommand.Group("b", "B", 2);
        var command = new ListCommand(fixture.manager, player -> player == viewer.player ? group : other);
        var plain = PlainTextComponentSerializer.plainText();
        String visible = "1 player online\nA (1): " + viewer.name;
        check(plain.serialize(command.render(viewer.player)).equals(visible),
                "vanish permission alone revealed a hidden player or group");

        viewer.permissions.add(PaperVanishManager.SEE_PERMISSION);
        fixture.manager.refresh();
        String staff = "2 players online\nB (1): [hidden] " + hidden.name + "\nA (1): " + viewer.name;
        check(plain.serialize(command.render(viewer.player)).equals(staff),
                "staff list included a pending player or lost the hidden marker or group order");
        viewer.permissions.clear();
        check(plain.serialize(command.render(viewer.player)).equals(visible),
                "list exposed a hidden player after permission revocation before refresh");
    }

    private static void joiningViewersAndMetadataOwnership() {
        Fixture fixture = new Fixture();
        FakePlayer target = fixture.player("Target");
        fixture.join(target);
        fixture.receive(target, VanishBridgeProtocol.status(1, true));
        FakePlayer normal = fixture.player("NewNormal");
        FakePlayer moderator = fixture.player("NewModerator", "crabutilities.staffchat");
        fixture.join(normal);
        fixture.join(moderator);
        check(!normal.canSee(target) && moderator.canSee(target),
                "new viewers did not receive the existing player's vanish visibility");

        Plugin otherPlugin = fixture.plugin("OtherPlugin");
        target.metadata.put(otherPlugin, new FixedMetadataValue(otherPlugin, true));
        PlayerQuitEvent quit = new PlayerQuitEvent(target.player, Component.text("Left"),
                PlayerQuitEvent.QuitReason.DISCONNECTED);
        fixture.manager.onQuit(quit);
        check(quit.quitMessage() == null, "backend quit announcement was not suppressed");
        check(!target.metadata.containsKey(fixture.plugin) && target.metadata.containsKey(otherPlugin),
                "quit did not remove only this plugin's vanish metadata");
        target.sent.clear();
        fixture.manager.refresh();
        check(target.sent.size() == 1 && VanishBridgeProtocol.decode(target.sent.getFirst()).ready(),
                "quit retained the previous backend session's authoritative state");
    }

    private static void independentPluginVisibilityClaims() {
        Fixture fixture = new Fixture();
        FakePlayer target = fixture.player("Target");
        FakePlayer normal = fixture.player("Normal");
        Plugin otherPlugin = fixture.plugin("OtherPlugin");
        fixture.join(target);
        fixture.receive(target, VanishBridgeProtocol.status(1, true));
        normal.player.showPlayer(otherPlugin, target.player);
        check(!normal.canSee(target), "another plugin's showPlayer bypassed native vanish");

        normal.player.hidePlayer(otherPlugin, target.player);
        fixture.receive(target, VanishBridgeProtocol.status(2, false));
        check(!normal.canSee(target) && normal.hiddenBy.get(target.id).equals(Set.of(otherPlugin)),
                "native unvanish removed another plugin's visibility claim");
        normal.player.showPlayer(otherPlugin, target.player);
        check(normal.canSee(target), "native unvanish retained its own hidden claim");
    }

    private static void staleAndInvalidMessages() {
        Fixture fixture = new Fixture();
        FakePlayer target = fixture.player("Target");
        FakePlayer normal = fixture.player("Normal");
        fixture.join(target);
        fixture.receive(target, VanishBridgeProtocol.status(5, true));
        target.sent.clear();
        fixture.operations.clear();

        fixture.receive(target, VanishBridgeProtocol.status(4, false));
        fixture.receive(target, VanishBridgeProtocol.ready());
        fixture.receive(target, new byte[]{VanishBridgeProtocol.VERSION, 1});
        fixture.manager.onPluginMessageReceived("other:channel", target.player,
                VanishBridgeProtocol.status(6, false));
        target.online = false;
        fixture.receive(target, VanishBridgeProtocol.status(6, false));
        check(fixture.manager.isVanished(target.player) && !normal.canSee(target),
                "stale, malformed, READY or unrelated messages changed authoritative state");
        check(target.sent.isEmpty() && fixture.operations.isEmpty(),
                "ignored messages updated visibility, notified consumers or sent an acknowledgement");
    }

    private static void pingCountAndPlayerPreview() throws ReflectiveOperationException {
        Fixture fixture = new Fixture();
        FakePlayer visible = fixture.player("Visible");
        FakePlayer vanished = fixture.player("Vanished");
        FakePlayer pending = fixture.player("Pending");
        fixture.receive(visible, VanishBridgeProtocol.status(1, false));
        fixture.receive(vanished, VanishBridgeProtocol.status(1, true));
        var ping = testPing(fixture.online);
        for (Player player : fixture.online) {
            ping.getListedPlayers().add(new PaperServerListPingEvent.ListedPlayerInfo(
                    player.getName(), player.getUniqueId()));
        }
        ping.getListedPlayers().add(new PaperServerListPingEvent.ListedPlayerInfo("Unknown", UUID.randomUUID()));
        fixture.manager.onPing(ping);
        if (PaperServerListPingEvent.class.getConstructors()[0].getParameterCount() == 8) {
            check("support.example.org".equals(PaperServerListPingEvent.class.getMethod("getContact").invoke(ping)),
                    "vanish filtering changed server contact details");
        }
        check(ping.getNumPlayers() == 1, "ping player count included vanished or pending players");
        check(ping.getListedPlayers().equals(List.of(new PaperServerListPingEvent.ListedPlayerInfo(
                        visible.name, visible.id))),
                "ping preview included vanished, pending or unknown profiles");
    }

    private static final class Fixture {
        final List<Player> online = new ArrayList<>();
        final List<String> operations = new ArrayList<>();
        final Server server = proxy(Server.class, (instance, method, args) ->
                method.getName().equals("getOnlinePlayers") ? online : defaultValue(method.getReturnType()));
        final Plugin plugin = plugin("CrabUtilities");
        final PaperVanishManager manager = new PaperVanishManager(plugin,
                player -> operations.add("status:" + player.getName()));

        Plugin plugin(String name) {
            Logger logger = Logger.getAnonymousLogger();
            logger.setLevel(Level.OFF);
            return proxy(Plugin.class, (instance, method, args) -> switch (method.getName()) {
                case "getServer" -> server;
                case "getLogger" -> logger;
                case "getName", "toString" -> name;
                case "equals" -> instance == args[0];
                case "hashCode" -> System.identityHashCode(instance);
                default -> defaultValue(method.getReturnType());
            });
        }

        FakePlayer player(String name, String... permissions) {
            FakePlayer result = new FakePlayer(this, name, permissions);
            online.add(result.player);
            return result;
        }

        PlayerJoinEvent join(FakePlayer player) {
            PlayerJoinEvent event = new PlayerJoinEvent(player.player, Component.text("Joined"));
            manager.onJoin(event);
            return event;
        }

        void receive(FakePlayer player, byte[] payload) {
            manager.onPluginMessageReceived(VanishBridgeProtocol.CHANNEL, player.player, payload);
        }
    }

    private static final class FakePlayer {
        final String name;
        final UUID id;
        final Set<String> permissions;
        final Map<UUID, Set<Plugin>> hiddenBy = new HashMap<>();
        final Map<Plugin, MetadataValue> metadata = new HashMap<>();
        final List<byte[]> sent = new ArrayList<>();
        final List<Mob> nearby = new ArrayList<>();
        final CraftPersistentDataContainer data = new CraftPersistentDataContainer(new CraftPersistentDataTypeRegistry());
        final Player player;
        boolean online = true;
        boolean silent;
        boolean collidable = true;
        boolean affectsSpawning = true;
        boolean sleepingIgnored;

        FakePlayer(Fixture fixture, String name, String... permissions) {
            this.name = name;
            this.id = UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
            this.permissions = new HashSet<>(List.of(permissions));
            player = proxy(Player.class, (instance, method, args) -> switch (method.getName()) {
                case "getName", "toString" -> name;
                case "getUniqueId" -> id;
                case "getNearbyEntities" -> nearby;
                case "getPersistentDataContainer" -> data;
                case "isSilent" -> silent;
                case "setSilent" -> silent = (boolean) args[0];
                case "isCollidable" -> collidable;
                case "setCollidable" -> collidable = (boolean) args[0];
                case "getAffectsSpawning" -> affectsSpawning;
                case "setAffectsSpawning" -> affectsSpawning = (boolean) args[0];
                case "isSleepingIgnored" -> sleepingIgnored;
                case "setSleepingIgnored" -> sleepingIgnored = (boolean) args[0];
                case "getServer" -> fixture.server;
                case "displayName" -> Component.text(name);
                case "isOnline" -> online;
                case "hasPermission" -> this.permissions.contains(args[0]);
                case "canSee" -> !hiddenBy.containsKey(((Player) args[0]).getUniqueId());
                case "setVisibleByDefault" -> throw new AssertionError(
                        "vanish must preserve other plugins' visibility claims");
                case "showPlayer", "hidePlayer" -> {
                    Player target = (Player) args[1];
                    boolean shown = method.getName().equals("showPlayer");
                    Set<Plugin> claims = hiddenBy.computeIfAbsent(target.getUniqueId(), ignored -> new HashSet<>());
                    if (shown) claims.remove((Plugin) args[0]);
                    else claims.add((Plugin) args[0]);
                    if (claims.isEmpty()) hiddenBy.remove(target.getUniqueId());
                    fixture.operations.add((shown ? "show:" : "hide:") + name + ":" + target.getName());
                    yield null;
                }
                case "setMetadata" -> {
                    check(args[0].equals("vanished"), "unexpected metadata key");
                    MetadataValue value = (MetadataValue) args[1];
                    metadata.put(value.getOwningPlugin(), value);
                    yield null;
                }
                case "removeMetadata" -> { metadata.remove((Plugin) args[1]); yield null; }
                case "sendPluginMessage" -> {
                    check(args[0] == fixture.plugin && args[1].equals(VanishBridgeProtocol.CHANNEL),
                            "proxy message used the wrong plugin or channel");
                    sent.add((byte[]) args[2]);
                    fixture.operations.add("send:" + name);
                    yield null;
                }
                case "equals" -> instance == args[0];
                case "hashCode" -> System.identityHashCode(instance);
                default -> defaultValue(method.getReturnType());
            });
        }

        boolean canSee(FakePlayer target) {
            return player.canSee(target.player);
        }
    }

    private static PaperServerListPingEvent testPing(List<Player> players) throws ReflectiveOperationException {
        var client = proxy(StatusClient.class, (instance, method, args) ->
                (method.getName().equals("getAddress") || method.getName().equals("getSocketAddress"))
                        ? new InetSocketAddress("127.0.0.1", 25565)
                        : defaultValue(method.getReturnType()));
        // Paper 26.4 added the trailing server contact details.
        var constructor = PaperServerListPingEvent.class.getConstructors()[0];
        Object[] args = {client, Component.empty(), players.size(), 100, "Test", 0, null, "support.example.org"};
        return (PaperServerListPingEvent) constructor.newInstance(java.util.Arrays.copyOf(args, constructor.getParameterCount()));
    }

    private static <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive() || type == void.class) return null;
        if (type == boolean.class) return false;
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0F;
        if (type == double.class) return 0D;
        if (type == char.class) return '\0';
        throw new IllegalArgumentException("Unsupported primitive: " + type);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
