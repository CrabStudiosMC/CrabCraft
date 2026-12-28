package crabcraft.net.crabUtilities.chat;

import crabcraft.net.crabUtilities.CrabUtilities;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class MentionAutocompleteListener implements Listener {

    private final CrabUtilities plugin;
    private final Map<UUID, Set<String>> sentCompletions = new HashMap<>();
    private boolean refreshPending;

    public MentionAutocompleteListener(CrabUtilities plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        plugin.refreshMentionAutocomplete();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        sentCompletions.remove(event.getPlayer().getUniqueId());
        plugin.refreshMentionAutocomplete();
    }

    // Join, quit, nickname and visibility changes can all arrive in the same tick.
    public void queueRefresh() {
        if (refreshPending) return;
        refreshPending = true;
        Bukkit.getScheduler().runTask(plugin, () -> {
            refreshPending = false;
            refreshAll();
        });
    }

    public void refreshAll() {
        String prefix = plugin.getConfig().getString("global-chat.mentions.prefix", "@");
        boolean enabled = plugin.getConfig().getBoolean("global-chat.mentions.enabled", true)
                && prefix != null && !prefix.isEmpty();
        List<Player> online = List.copyOf(Bukkit.getOnlinePlayers());
        // Only materialise a player list once per distinct visibility set in this snapshot.
        Map<BitSet, Set<String>> byRoster = new HashMap<>();
        for (Player viewer : online) {
            if (!enabled) {
                syncCompletions(viewer, Set.of());
                continue;
            }
            BitSet visible = new BitSet(online.size());
            for (int i = 0; i < online.size(); i++) {
                if (viewer.canSee(online.get(i))) visible.set(i);
            }
            syncCompletions(viewer, byRoster.computeIfAbsent(visible, roster ->
                    mentionCompletions(roster.stream().mapToObj(online::get).toList(), prefix)));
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
