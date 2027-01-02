package crabcraft.net.crabUtilities;

import com.destroystokyo.paper.event.entity.EndermanAttackPlayerEvent;
import com.destroystokyo.paper.event.entity.PhantomPreSpawnEvent;
import com.destroystokyo.paper.event.player.PlayerPickupExperienceEvent;
import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent;
import com.destroystokyo.paper.event.server.PaperServerListPingEvent;
import crabcraft.net.crabUtilities.vanish.VanishBridgeProtocol;
import io.papermc.paper.event.entity.EntityInsideBlockEvent;
import io.papermc.paper.event.entity.WardenAngerChangeEvent;
import net.kyori.adventure.text.Component;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import org.bukkit.GameEvent;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.CommandSender;
import org.bukkit.craftbukkit.entity.CraftExperienceOrb;
import org.bukkit.craftbukkit.entity.CraftMob;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Warden;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.EntityBlockFormEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerAdvancementDoneEvent;
import org.bukkit.event.player.PlayerAttemptPickupItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerPickupArrowEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.raid.RaidTriggerEvent;
import org.bukkit.event.vehicle.VehicleEntityCollisionEvent;
import org.bukkit.event.world.GenericGameEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.bukkit.scheduler.BukkitTask;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Applies the proxy's vanish state using Paper's entity and tab visibility packets. */
public final class PaperVanishManager implements Listener, PluginMessageListener {

    public static final String SEE_PERMISSION = "crabutilities.vanish.see";
    private static final String STAFF_PERMISSION = "crabutilities.staffchat";
    private static final NamespacedKey TEMPORARY_SILENCE = NamespacedKey.fromString("crabutilities:temporary_silence");
    private static final Component DEFAULT_REMINDER = CrabMessages.text("You are ")
            .append(CrabMessages.accent("vanished"));

    private final Plugin plugin;
    private final Consumer<Player> onStatusChanged;
    private final Supplier<Component> reminder;
    private final Map<UUID, VanishBridgeProtocol.Message> states = new ConcurrentHashMap<>();
    private final Map<UUID, PlayerFlags> originalFlags = new HashMap<>();
    private final VarHandle orbTarget;
    private BukkitTask refreshTask;

    public PaperVanishManager(Plugin plugin, Consumer<Player> onStatusChanged) {
        this(plugin, onStatusChanged, () -> DEFAULT_REMINDER);
    }

    PaperVanishManager(Plugin plugin, Consumer<Player> onStatusChanged, Supplier<Component> reminder) {
        this.plugin = plugin;
        this.onStatusChanged = onStatusChanged;
        this.reminder = reminder;
        this.orbTarget = findOrbTarget();
    }

    public void start() {
        var server = plugin.getServer();
        server.getMessenger().registerOutgoingPluginChannel(plugin, VanishBridgeProtocol.CHANNEL);
        server.getMessenger().registerIncomingPluginChannel(plugin, VanishBridgeProtocol.CHANNEL, this);
        server.getPluginManager().registerEvents(this, plugin);
        for (Player player : server.getOnlinePlayers()) {
            prepare(player);
        }
        refreshTask = server.getScheduler().runTaskTimer(plugin, this::refresh, 1L, 20L);
    }

    public void shutdown() {
        if (refreshTask != null) refreshTask.cancel();
        HandlerList.unregisterAll(this);
        plugin.getServer().getMessenger().unregisterIncomingPluginChannel(
                plugin, VanishBridgeProtocol.CHANNEL, this);
        plugin.getServer().getMessenger().unregisterOutgoingPluginChannel(plugin, VanishBridgeProtocol.CHANNEL);
        for (Player target : plugin.getServer().getOnlinePlayers()) {
            if (!isPending(target) && isVanished(target)) target.sendActionBar(Component.empty());
            restoreFlags(target);
            target.removeMetadata("vanished", plugin);
            for (Player viewer : plugin.getServer().getOnlinePlayers()) {
                if (!viewer.equals(target)) viewer.showPlayer(plugin, target);
            }
        }
        states.clear();
        originalFlags.clear();
    }

    public boolean isPending(Player player) {
        return !states.containsKey(player.getUniqueId());
    }

    /** Unknown backend sessions stay hidden until the proxy supplies their state. */
    public boolean isVanished(Player player) {
        var state = states.get(player.getUniqueId());
        return state == null || state.vanished();
    }

    public static boolean canSeeVanished(CommandSender viewer) {
        return viewer.hasPermission(SEE_PERMISSION) || viewer.hasPermission(STAFF_PERMISSION);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        // Paper fires this before initial tab packets and entity tracking.
        prepare(event.getPlayer());
        // Velocity owns the network's join/leave announcements.
        event.joinMessage(null);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onQuit(PlayerQuitEvent event) {
        event.quitMessage(null);
        restoreFlags(event.getPlayer());
        states.remove(event.getPlayer().getUniqueId());
        event.getPlayer().removeMetadata("vanished", plugin);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onRespawn(PlayerPostRespawnEvent event) {
        Player player = event.getPlayer();
        if (originalFlags.containsKey(player.getUniqueId())) hidePresence(player);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        Player killer = victim.getKiller();
        if (isVanished(victim) || killer != null && isVanished(killer)) event.deathMessage(null);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onAdvancement(PlayerAdvancementDoneEvent event) {
        // Paper sends this system message to everyone, even viewers who cannot see the player.
        if (isVanished(event.getPlayer())) event.message(null);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTarget(EntityTargetLivingEntityEvent event) {
        if (!(event.getTarget() instanceof Player player) || !isVanished(player)) return;
        if (event.getEntity() instanceof CraftExperienceOrb orb) {
            // A hidden player standing closer must not prevent XP reaching another player.
            var handle = orb.getHandle();
            var nearest = handle.level().getNearestPlayer(handle.getX(), handle.getY(), handle.getZ(), 8,
                    candidate -> candidate.isAlive() && !candidate.isSpectator()
                            && candidate.getBukkitEntity() instanceof Player other && !isVanished(other));
            if (nearest != null) {
                event.setTarget(nearest.getBukkitEntity());
                return;
            }
        }
        if (event.getEntity() instanceof Mob || event.getEntity() instanceof ExperienceOrb) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEndermanStare(EndermanAttackPlayerEvent event) {
        if (isVanished(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onWardenAnger(WardenAngerChangeEvent event) {
        if (event.getTarget() instanceof Player player && isVanished(player)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (!isVanished(event.getPlayer())) return;
        if (event.getAction() == Action.PHYSICAL) {
            // Includes weighted plates, farmland, turtle eggs, redstone ore and dripleaf.
            event.setCancelled(true);
        } else if (event.getAction() == Action.RIGHT_CLICK_BLOCK && event.getHand() == EquipmentSlot.HAND) {
            SilentContainer.open(event);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInsideBlock(EntityInsideBlockEvent event) {
        // Unattached tripwire skips the physical interaction event.
        if (event.getEntity() instanceof Player player && isVanished(player)
                && event.getBlock().getType() == Material.TRIPWIRE) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFrostWalker(EntityBlockFormEvent event) {
        if (event.getEntity() instanceof Player player && isVanished(player)
                && event.getNewState().getType() == Material.FROSTED_ICE) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onVibration(GenericGameEvent event) {
        if (!(event.getEntity() instanceof Player player) || !isVanished(player)) return;
        var type = event.getEvent();
        if (type == GameEvent.STEP || type == GameEvent.SWIM || type == GameEvent.SPLASH
                || type == GameEvent.HIT_GROUND || type == GameEvent.BOUNCE || type == GameEvent.FLAP
                || type == GameEvent.ELYTRA_GLIDE || type == GameEvent.ENTITY_DAMAGE || type == GameEvent.ENTITY_DIE) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onAttemptPickup(PlayerAttemptPickupItemEvent event) {
        // Cancelling the attempt also suppresses the item flying towards the player.
        if (isVanished(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && isVanished(player)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPickupArrow(PlayerPickupArrowEvent event) {
        if (isVanished(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPickupExperience(PlayerPickupExperienceEvent event) {
        if (isVanished(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onVehicleCollision(VehicleEntityCollisionEvent event) {
        if (event.getEntity() instanceof Player player && isVanished(player)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPhantomSpawn(PhantomPreSpawnEvent event) {
        if (event.getSpawningEntity() instanceof Player player && isVanished(player)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onRaid(RaidTriggerEvent event) {
        if (isVanished(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPing(PaperServerListPingEvent event) {
        event.setNumPlayers((int) plugin.getServer().getOnlinePlayers().stream()
                .filter(player -> !isVanished(player)).count());
        event.getListedPlayers().removeIf(info -> {
            var state = states.get(info.id());
            return state == null || state.vanished();
        });
    }

    @Override
    public void onPluginMessageReceived(String channel, Player carrier, byte[] payload) {
        if (!VanishBridgeProtocol.CHANNEL.equals(channel) || !carrier.isOnline()) return;
        VanishBridgeProtocol.Message message;
        try {
            message = VanishBridgeProtocol.decode(payload);
        } catch (IllegalArgumentException e) {
            plugin.getLogger().warning("Ignored malformed proxy vanish state: " + e.getMessage());
            return;
        }
        if (message.ready()) return;
        var previous = states.get(carrier.getUniqueId());
        if (previous != null && message.revision() < previous.revision()) return;

        states.put(carrier.getUniqueId(), message);
        updateMetadata(carrier, message.vanished());
        if (message.vanished() && (previous == null || !previous.vanished())) {
            hidePresence(carrier);
            clearTargets(carrier);
        } else if (!message.vanished()) {
            restoreFlags(carrier);
        }
        if (message.vanished()) carrier.sendActionBar(reminder.get());
        else if (previous != null && previous.vanished()) carrier.sendActionBar(Component.empty());
        refreshVisibility(carrier);
        onStatusChanged.accept(carrier);
        // An acknowledgement means the visibility rules have already been applied.
        carrier.sendPluginMessage(plugin, VanishBridgeProtocol.CHANNEL, payload);
    }

    private record PlayerFlags(boolean silent, boolean collidable, boolean affectsSpawning, boolean sleepingIgnored) {}

    private void hidePresence(Player player) {
        var flags = originalFlags.computeIfAbsent(player.getUniqueId(), id -> new PlayerFlags(
                player.isSilent(), player.isCollidable(), player.getAffectsSpawning(), player.isSleepingIgnored()));
        // Minecraft saves Silent to player data. Mark only silence we applied in case the server crashes.
        if (!flags.silent()) player.getPersistentDataContainer().set(TEMPORARY_SILENCE, PersistentDataType.BOOLEAN, true);
        player.setSilent(true);
        player.setCollidable(false);
        player.setAffectsSpawning(false);
        player.setSleepingIgnored(true);
    }

    private void restoreFlags(Player player) {
        PlayerFlags flags = originalFlags.remove(player.getUniqueId());
        if (flags == null) return;
        player.setSilent(flags.silent());
        player.getPersistentDataContainer().remove(TEMPORARY_SILENCE);
        player.setCollidable(flags.collidable());
        player.setAffectsSpawning(flags.affectsSpawning());
        player.setSleepingIgnored(flags.sleepingIgnored());
    }

    // Paper only fires a target event when an orb changes targets. An existing target is private.
    private VarHandle findOrbTarget() {
        try {
            var orb = net.minecraft.world.entity.ExperienceOrb.class;
            return MethodHandles.privateLookupIn(orb, MethodHandles.lookup())
                    .findVarHandle(orb, "followingPlayer", net.minecraft.world.entity.player.Player.class);
        } catch (ReflectiveOperationException e) {
            plugin.getLogger().warning("Unable to clear existing XP orb targets on vanish: " + e);
            return null;
        }
    }

    private void clearTargets(Player player) {
        // Scan once on entering vanish, out to the usual hostile mob despawn distance.
        for (var entity : player.getNearbyEntities(128, 128, 128)) {
            if (entity instanceof CraftExperienceOrb orb && orbTarget != null) {
                orbTarget.compareAndSet(orb.getHandle(), ((CraftPlayer) player).getHandle(), null);
            }
            if (!(entity instanceof Mob mob)) continue;
            if (player.equals(mob.getTarget())) {
                mob.setTarget(null);
                mob.getPathfinder().stopPathfinding();
            }
            if (mob instanceof Warden warden) warden.clearAnger(player);
            // Piglins and wardens keep attack targets separately from Mob#setTarget.
            if (!(mob instanceof CraftMob craftMob)) continue;
            var brain = craftMob.getHandle().getBrain();
            var target = ((CraftPlayer) player).getHandle();
            if (brain.isMemoryValue(MemoryModuleType.ATTACK_TARGET, target)) {
                brain.eraseMemory(MemoryModuleType.ATTACK_TARGET);
                brain.eraseMemory(MemoryModuleType.WALK_TARGET);
            }
            if (brain.isMemoryValue(MemoryModuleType.ROAR_TARGET, target)) {
                brain.eraseMemory(MemoryModuleType.ROAR_TARGET);
            }
            if (brain.isMemoryValue(MemoryModuleType.ANGRY_AT, player.getUniqueId())) {
                brain.eraseMemory(MemoryModuleType.ANGRY_AT);
            }
        }
    }

    private void prepare(Player player) {
        states.remove(player.getUniqueId());
        if (player.getPersistentDataContainer().has(TEMPORARY_SILENCE)) {
            player.setSilent(false);
            player.getPersistentDataContainer().remove(TEMPORARY_SILENCE);
        }
        updateMetadata(player, true);
        refreshVisibility(player);
        for (Player target : plugin.getServer().getOnlinePlayers()) {
            if (!target.equals(player) && isVanished(target)) applyVisibility(player, target);
        }
    }

    void refresh() {
        for (Player target : plugin.getServer().getOnlinePlayers()) {
            var state = states.get(target.getUniqueId());
            if (state == null) {
                target.sendPluginMessage(plugin, VanishBridgeProtocol.CHANNEL, VanishBridgeProtocol.ready());
            } else if (state.vanished()) {
                target.sendActionBar(reminder.get());
            }
            if (isVanished(target) && refreshVisibility(target)) onStatusChanged.accept(target);
        }
    }

    private boolean refreshVisibility(Player target) {
        boolean changed = false;
        for (Player viewer : plugin.getServer().getOnlinePlayers()) {
            if (!viewer.equals(target)) changed |= applyVisibility(viewer, target);
        }
        return changed;
    }

    private boolean applyVisibility(Player viewer, Player target) {
        // Pending players are hidden from moderators too until their state is known.
        boolean visible = !isVanished(target) || states.containsKey(target.getUniqueId())
                && canSeeVanished(viewer);
        boolean previouslyVisible = viewer.canSee(target);
        if (visible) viewer.showPlayer(plugin, target);
        else viewer.hidePlayer(plugin, target);
        return previouslyVisible != viewer.canSee(target);
    }

    private void updateMetadata(Player player, boolean vanished) {
        if (vanished) player.setMetadata("vanished", new FixedMetadataValue(plugin, true));
        else player.removeMetadata("vanished", plugin);
    }
}
