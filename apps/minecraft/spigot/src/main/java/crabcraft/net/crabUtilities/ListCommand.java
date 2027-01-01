package crabcraft.net.crabUtilities;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.luckperms.api.LuckPerms;
import org.bukkit.Server;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;
import java.util.function.Function;

final class ListCommand implements CommandExecutor {

    record Group(String id, String label, int weight) {}

    private static final Group PLAYERS = new Group("default", "Players", 0);
    private static final Comparator<Group> GROUP_ORDER = Comparator.comparingInt(Group::weight)
            .reversed().thenComparing(Group::id);
    private static final JoinConfiguration SEPARATOR = JoinConfiguration.separator(CrabMessages.muted(", "));

    private final PaperVanishManager vanish;
    private final Function<Player, Group> primaryGroup;

    ListCommand(PaperVanishManager vanish, Function<Player, Group> primaryGroup) {
        this.vanish = vanish;
        this.primaryGroup = primaryGroup;
    }

    static Function<Player, Group> groups(Server server) {
        if (!server.getPluginManager().isPluginEnabled("LuckPerms")) return player -> PLAYERS;
        LuckPerms api = server.getServicesManager().load(LuckPerms.class);
        if (api == null) return player -> PLAYERS;
        return player -> {
            var user = api.getUserManager().getUser(player.getUniqueId());
            String id = user == null ? "default" : user.getPrimaryGroup();
            var group = api.getGroupManager().getGroup(id);
            String label = group == null ? null : group.getDisplayName();
            if (label == null || label.isBlank()) {
                label = id.equals("default") ? "Players" : Character.toUpperCase(id.charAt(0)) + id.substring(1);
            }
            return new Group(id, label, group == null ? 0 : group.getWeight().orElse(0));
        };
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        sender.sendMessage(args.length == 0 ? render(sender) : CrabMessages.error("Usage: " + command.getUsage()));
        return true;
    }

    Component render(CommandSender sender) {
        boolean seeHidden = PaperVanishManager.canSeeVanished(sender);
        var groups = new TreeMap<Group, List<Player>>(GROUP_ORDER);
        int total = 0;
        for (Player player : sender.getServer().getOnlinePlayers()) {
            if (vanish.isPending(player) || (!seeHidden && vanish.isVanished(player))) continue;
            if (sender instanceof Player viewer && !viewer.canSee(player)) continue;
            groups.computeIfAbsent(primaryGroup.apply(player), ignored -> new ArrayList<>()).add(player);
            total++;
        }

        var result = Component.text().append(CrabMessages.highlight(String.valueOf(total)))
                .append(CrabMessages.accent(total == 1 ? " player online" : " players online"));
        groups.forEach((group, players) -> {
            players.sort(Comparator.comparing(NicknameComponentResolver::plainNicknameOrName,
                    String.CASE_INSENSITIVE_ORDER));
            result.appendNewline().append(CrabMessages.highlight(group.label()))
                    .append(CrabMessages.muted(" (" + players.size() + "): "))
                    .append(Component.join(SEPARATOR, players.stream().map(this::name).toList()));
        });
        return result.build();
    }

    private Component name(Player player) {
        Component name = player.displayName().colorIfAbsent(CrabMessages.TEXT);
        return vanish.isVanished(player) ? CrabMessages.muted("[hidden] ").append(name) : name;
    }
}
