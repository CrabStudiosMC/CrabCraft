package crabcraft.net.crabUtilities.update;

import crabcraft.net.crabUtilities.CrabUtilities;
import crabcraft.net.crabUtilities.CrabMessages;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;

import java.util.List;

public class UpdateCommand {

    private final CrabUtilities plugin;
    private final UpdateService service;

    public UpdateCommand(CrabUtilities plugin, UpdateService service) {
        this.plugin = plugin;
        this.service = service;
    }

    public boolean handle(CommandSender sender, String[] args) {
        if (!sender.hasPermission("crabutilities.update")) {
            sender.sendMessage(CrabMessages.error(
                    "You don't have permission to run update commands."));
            return true;
        }
        switch (args.length < 2 ? "" : args[1].toLowerCase()) {
            case "check" -> runAsync(sender, false);
            case "download" -> runAsync(sender, true);
            case "status" -> sendStatus(sender);
            default -> sendUsage(sender);
        }
        return true;
    }

    public List<String> tabComplete(String[] args) {
        if (args.length != 2) return List.of();
        String prefix = args[1].toLowerCase();
        return List.of("check", "download", "status").stream().filter(o -> o.startsWith(prefix)).toList();
    }

    private void runAsync(CommandSender sender, boolean download) {
        sender.sendMessage(CrabMessages.text(
                download ? "Checking and downloading..." : "Checking for updates..."));
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () ->
                service.runCheck(download, msg ->
                        Bukkit.getScheduler().runTask(plugin, () ->
                                sender.sendMessage(stateComponent(service.getState(), msg)))));
    }

    private void sendStatus(CommandSender sender) {
        UpdateService.State s = service.getState();
        ReleaseInfo seen = service.getLastSeen();
        String err = service.getLastError();

        sender.sendMessage(CrabMessages.accent("CrabUtilities update status"));
        sender.sendMessage(CrabMessages.label(
                "Running", plugin.getDescription().getVersion()));
        sender.sendMessage(CrabMessages.label("State", stateComponent(s, s.name().toLowerCase())));
        sender.sendMessage(CrabMessages.label(
                "Last check", service.lastCheckAgo()));
        if (seen != null) {
            Component latest = CrabMessages.text(seen.tag());
            if (seen.prerelease()) {
                latest = latest.append(CrabMessages.warning(" (pre-release)"));
            }
            sender.sendMessage(CrabMessages.label("Latest seen", latest));
        }
        if (err != null) {
            sender.sendMessage(CrabMessages.label(
                    "Last error", CrabMessages.error(err)));
        }
    }

    private void sendUsage(CommandSender sender) {
        sender.sendMessage(CrabMessages.error(
                "Usage: /crabutilities update <check|download|status>"));
    }

    private static Component stateComponent(UpdateService.State state, String label) {
        return switch (state) {
            case ERROR -> CrabMessages.error(label);
            case READY, UP_TO_DATE -> CrabMessages.success(label);
            case CHECKING, DOWNLOADING -> CrabMessages.warning(label);
            case IDLE -> CrabMessages.text(label);
        };
    }
}
