package crabcraft.net.crabUtilities.heads;

import crabcraft.net.crabUtilities.CrabUtilities;
import crabcraft.net.crabUtilities.NicknameComponentResolver;
import crabcraft.net.crabUtilities.config.MessageTemplates;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Locale;

public class PlayerHeadDropsListener implements Listener {

    private final CrabUtilities plugin;

    public PlayerHeadDropsListener(final CrabUtilities plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerDeath(final PlayerDeathEvent event) {
        if (!this.plugin.getConfig().getBoolean("tweaks.player-head-drops.enabled", false)) {
            return;
        }
        final Player victim = event.getEntity();
        final Player killer = victim.getKiller();
        if (killer == null || plugin.isVanished(victim) || plugin.isVanished(killer)) {
            return;
        }

        final ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        if (!(head.getItemMeta() instanceof final SkullMeta meta)) {
            return;
        }
        meta.setOwningPlayer(victim);
        final MessageTemplates messages = plugin.messages();
        meta.displayName(messages.render("player-head.name", Placeholder.component("victim", name(victim)))
                .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
        meta.lore(List.of(
                messages.render("player-head.killed-by", Placeholder.component("killer", name(killer)))
                        .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE),
                messages.render("player-head.killed-on", Placeholder.unparsed("date", formatDate(LocalDate.now())))
                        .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)));
        head.setItemMeta(meta);
        event.getDrops().add(head);
    }

    private static Component name(Player player) {
        Component nickname = NicknameComponentResolver.forPlayer(player);
        return nickname != null ? nickname : Component.text(player.getName());
    }

    private static String formatDate(final LocalDate date) {
        final int day = date.getDayOfMonth();
        final String suffix = switch (day) {
            case 1, 21, 31 -> "st";
            case 2, 22 -> "nd";
            case 3, 23 -> "rd";
            default -> "th";
        };
        return day + suffix + " " + date.getMonth().getDisplayName(TextStyle.FULL, Locale.ENGLISH);
    }
}
