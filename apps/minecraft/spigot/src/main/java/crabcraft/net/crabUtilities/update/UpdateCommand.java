package crabcraft.net.crabUtilities.update;

import crabcraft.net.crabUtilities.CrabUtilities;
import crabcraft.net.crabUtilities.CrabMessages;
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
            sender.sendMessage(CrabMessages.NO_PERMISSION);
            return true;
        }
        switch (args.length < 2 ? "" : args[1].toLowerCase()) {
            case "check" -> runAsync(sender, false);
            case "download" -> runAsync(sender, true);
            case "status" -> service.sendStatus(sender, "CrabUtilities update status");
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
                                sender.sendMessage(msg))));
    }

    private void sendUsage(CommandSender sender) {
        sender.sendMessage(CrabMessages.error(
                "Usage: /crabutilities update <check|download|status>"));
    }
}
