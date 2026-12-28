package crabcraft.net.crabUtilities.chat;

import crabcraft.net.crabUtilities.CrabUtilities;
import crabcraft.net.crabUtilities.PlayerVisibility;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class MentionAutocompleteListener implements Listener {

    private final CrabUtilities plugin;
    private final Map<UUID, Set<String>> sentCompletions = new HashMap<>();
    private boolean joinRefreshPending;
    private boolean quitRefreshPending;

    public MentionAutocompleteListener(CrabUtilities plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        if (joinRefreshPending) return;
        joinRefreshPending = true;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            joinRefreshPending = false;
            refreshAll();
        }, 20L);
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        sentCompletions.remove(event.getPlayer().getUniqueId());
        if (quitRefreshPending) return;
        quitRefreshPending = true;
        Bukkit.getScheduler().runTask(plugin, () -> {
            quitRefreshPending = false;
            refreshAll();
        });
    }

    public void refreshAll() {
        if (!Bukkit.isPrimaryThread()) {
            Bukkit.getScheduler().runTask(plugin, this::refreshAll);
            return;
        }

        String prefix = plugin.getConfig().getString("global-chat.mentions.prefix", "@");
        boolean enabled = plugin.getConfig().getBoolean("global-chat.mentions.enabled", true)
                && prefix != null && !prefix.isEmpty();
        var online = Bukkit.getOnlinePlayers();
        // Most viewers see the same roster. Never share completions across different visibility sets.
        Map<List<Player>, Set<String>> byRoster = new HashMap<>();
        for (Player viewer : online) {
            Set<String> completions = enabled
                    ? byRoster.computeIfAbsent(PlayerVisibility.visibleTo(viewer, online),
                            visible -> mentionCompletions(visible, prefix))
                    : Set.of();
            syncCompletions(viewer, completions);
        }
    }

    static Set<String> mentionCompletions(List<Player> visible, String prefix) {
        var aliases = MentionProcessor.aliasIndex(visible);
        Set<String> completions = new LinkedHashSet<>();
        for (String name : aliases.completionNames().values()) {
            if (!name.isEmpty()) completions.add(prefix + name);
        }
        return Set.copyOf(completions);
    }

    private void syncCompletions(Player viewer, Set<String> completions) {
        Set<String> previous = sentCompletions.getOrDefault(viewer.getUniqueId(), Set.of());
        if (previous.equals(completions)) return;
        ArrayList<String> toRemove = new ArrayList<>(previous);
        toRemove.removeAll(completions);
        if (!toRemove.isEmpty()) {
            viewer.removeCustomChatCompletions(toRemove);
        }

        ArrayList<String> toAdd = new ArrayList<>(completions);
        toAdd.removeAll(previous);
        if (!toAdd.isEmpty()) {
            viewer.addCustomChatCompletions(toAdd);
        }

        if (completions.isEmpty()) {
            sentCompletions.remove(viewer.getUniqueId());
        } else {
            sentCompletions.put(viewer.getUniqueId(), completions);
        }
    }

}
