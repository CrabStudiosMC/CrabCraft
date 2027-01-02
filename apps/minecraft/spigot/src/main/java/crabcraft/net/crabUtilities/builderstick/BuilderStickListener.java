package crabcraft.net.crabUtilities.builderstick;

import crabcraft.net.crabUtilities.CrabUtilities;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.craftbukkit.block.CraftBlock;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

public final class BuilderStickListener implements Listener {
    public static final String ITEM_ID = "builders_stick";
    private final CrabUtilities plugin;
    private final Map<UUID, BuilderSession> sessions = new HashMap<>();
    private BuilderHistory history;
    private boolean enabled;
    private double chancePercent;

    public BuilderStickListener(CrabUtilities plugin) {
        this.plugin = plugin;
    }

    double archaeologyChance() {
        if (!enabled || chancePercent <= 0 || history == null || !history.ready()
                || !Bukkit.getPluginManager().isPluginEnabled("Nexo")) return 0;
        return chancePercent;
    }

    public void refresh() {
        sessions.clear();
        history = null;
        enabled = plugin.getConfig().getBoolean("builder-stick.enabled", false);
        if (!enabled) return;

        Object chance = plugin.getConfig().get("builder-stick.archaeology-chance-percent", 2.0);
        if (ArchaeologyPool.validChance(chance)) {
            chancePercent = ((Number) chance).doubleValue();
        } else {
            chancePercent = 0;
            plugin.getLogger().warning("Set builder-stick.archaeology-chance-percent to a number from 0 to 100. "
                    + "New archaeology drops are paused until gameplay reload.");
        }

        var plugins = plugin.getServer().getPluginManager();
        if (!plugins.isPluginEnabled("Nexo") || !plugins.isPluginEnabled("CoreProtect")) {
            plugin.getLogger().warning("Builder's Stick unavailable. Enable Nexo and CoreProtect.");
            return;
        }
        try {
            BuilderHistory candidate = new CoreProtectHistory(plugins.getPlugin("CoreProtect"));
            if (candidate.ready()) {
                history = candidate;
            } else {
                plugin.getLogger().warning("Builder's Stick requires CoreProtect api-enabled: true.");
            }
        } catch (RuntimeException | LinkageError failure) {
            disableEdits(failure);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onClick(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.LEFT_CLICK_BLOCK && action != Action.RIGHT_CLICK_BLOCK) return;
        if (!BuilderItem.matches(event.getItem())) return;

        boolean denied = event.useInteractedBlock() == Event.Result.DENY
                || event.useItemInHand() == Event.Result.DENY;
        event.setUseInteractedBlock(Event.Result.DENY);
        event.setUseItemInHand(Event.Result.DENY);
        // Retired debug-stick copies must never fall through to vanilla handling.
        if (denied || !enabled || event.getHand() != EquipmentSlot.HAND
                || event.getMaterial() != BuilderItem.MATERIAL) return;

        Player player = event.getPlayer();
        if (player.getGameMode() != GameMode.SURVIVAL && player.getGameMode() != GameMode.CREATIVE) return;
        BuilderSession session = sessions.computeIfAbsent(player.getUniqueId(), id -> new BuilderSession());
        if (!session.accept(Bukkit.getCurrentTick())) return;

        Block block = event.getClickedBlock();
        if (block == null || !mayInteract(player, block)) return;
        BlockData current = block.getBlockData();
        var keys = BuilderProperties.available(current);
        if (keys.isEmpty()) {
            player.sendActionBar(plugin.messages().render("builder-stick.no-properties"));
            return;
        }
        boolean selecting = action == Action.LEFT_CLICK_BLOCK;
        String key = session.property(keys, selecting, player.isSneaking());
        if (!selecting) {
            BlockData next = BuilderProperties.cycle(current, key, player.isSneaking());
            if (next == null || !apply(player, block, current, next)) {
                player.sendActionBar(plugin.messages().render("builder-stick.unavailable"));
                return;
            }
            current = next;
        }
        String property = switch (key) {
            case "up" -> "Post";
            case "type" -> "Slab";
            default -> capitalise(key);
        };
        String rawValue = BuilderProperties.value(current, key);
        String value = switch (rawValue) {
            case "true" -> key.equals("up") ? "On" : "Connected";
            case "false" -> key.equals("up") ? "Off" : "Disconnected";
            default -> capitalise(rawValue);
        };
        player.sendActionBar(plugin.messages().render("builder-stick.action-bar",
                Placeholder.unparsed("property", property), Placeholder.unparsed("value", value)));
    }

    private static String capitalise(String text) {
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    private static boolean mayInteract(Player player, Block block) {
        // Delegate spawn protection, op exemptions and world borders to this server.
        CraftBlock target = (CraftBlock) block;
        return ((CraftPlayer) player).getHandle().mayInteract(
                target.getCraftWorld().getHandle(), target.getPosition());
    }

    private boolean apply(Player player, Block block, BlockData current, BlockData next) {
        if (history == null) return false;
        try {
            if (history.apply(player.getName(), block, current, next)) return true;
            disableEdits(new IllegalStateException("Block edit or CoreProtect logging failed at " + block.getLocation()));
        } catch (RuntimeException | LinkageError failure) {
            disableEdits(failure);
        }
        return false;
    }

    private void disableEdits(Throwable failure) {
        history = null;
        plugin.getLogger().log(Level.SEVERE, "Builder's Stick paused until gameplay reload.", failure);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (BuilderItem.matches(event.getPlayer().getInventory().getItemInMainHand())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        sessions.remove(event.getPlayer().getUniqueId());
    }
}
