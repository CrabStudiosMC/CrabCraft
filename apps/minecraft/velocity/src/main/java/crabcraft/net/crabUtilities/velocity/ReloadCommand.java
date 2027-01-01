package crabcraft.net.crabUtilities.velocity;

import com.mojang.brigadier.tree.LiteralCommandNode;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.CommandSource;
import crabcraft.net.crabUtilities.CrabMessages;
import crabcraft.net.crabUtilities.velocity.tags.TagCommand;
import crabcraft.net.crabUtilities.velocity.update.UpdateService;

public class ReloadCommand {

    public static void register(CrabUtilitiesVelocity plugin) {
        LiteralCommandNode<CommandSource> node = BrigadierCommand.literalArgumentBuilder("crabutilitiesproxy")
                .requires(source -> source.hasPermission("crabutilities.reload")
                        || source.hasPermission("crabutilities.webapi")
                        || source.hasPermission("crabutilities.update")
                        || TagCommand.hasAnyPermission(source))
                .then(BrigadierCommand.literalArgumentBuilder("reload")
                        .requires(source -> source.hasPermission("crabutilities.reload"))
                        .executes(ctx -> {
                            try {
                                plugin.reload();
                            } catch (VelocityConfig.LoadException e) {
                                plugin.getLogger().warn("Reload cancelled. {}", e.getMessage());
                                ctx.getSource().sendMessage(CrabMessages.error(e.getMessage()));
                                return 0;
                            }
                            ctx.getSource().sendMessage(CrabMessages.success(
                                    "CrabUtilities Velocity config reloaded."));
                            return 1;
                        })
                )
                .then(BrigadierCommand.literalArgumentBuilder("webapi")
                        .requires(source -> source.hasPermission("crabutilities.webapi"))
                        .then(BrigadierCommand.literalArgumentBuilder("start")
                                .executes(ctx -> {
                                    if (plugin.getWebServer().start()) {
                                        ctx.getSource().sendMessage(CrabMessages.success(
                                                "Web API started."));
                                    } else {
                                        ctx.getSource().sendMessage(CrabMessages.error(
                                                "Web API already running or failed to start. Check the console."));
                                    }
                                    return 1;
                                })
                        )
                        .then(BrigadierCommand.literalArgumentBuilder("stop")
                                .executes(ctx -> {
                                    if (plugin.getWebServer().isRunning()) {
                                        plugin.getWebServer().stop();
                                        ctx.getSource().sendMessage(CrabMessages.success(
                                                "Web API stopped."));
                                    } else {
                                        ctx.getSource().sendMessage(CrabMessages.error(
                                                "Web API is not running."));
                                    }
                                    return 1;
                                })
                        )
                        .executes(ctx -> {
                            ctx.getSource().sendMessage(CrabMessages.error(
                                    "Usage: /crabutilitiesproxy webapi <start|stop>"));
                            return 0;
                        })
                )
                .then(BrigadierCommand.literalArgumentBuilder("update")
                        .requires(source -> source.hasPermission("crabutilities.update"))
                        .then(BrigadierCommand.literalArgumentBuilder("check")
                                .executes(ctx -> runCheck(plugin, ctx.getSource(), false)))
                        .then(BrigadierCommand.literalArgumentBuilder("download")
                                .executes(ctx -> runCheck(plugin, ctx.getSource(), true)))
                        .then(BrigadierCommand.literalArgumentBuilder("status")
                                .executes(ctx -> {
                                    sendStatus(plugin, ctx.getSource());
                                    return 1;
                                }))
                        .executes(ctx -> {
                            ctx.getSource().sendMessage(CrabMessages.error(
                                    "Usage: /crabutilitiesproxy update <check|download|status>"));
                            return 0;
                        })
                )
                .then(TagCommand.tree(plugin))
                .executes(ctx -> {
                    ctx.getSource().sendMessage(CrabMessages.error(
                            "Usage: /crabutilitiesproxy <reload|webapi|update|tags>"));
                    return 0;
                })
                .build();

        plugin.registerCommand(node);
    }

    private static int runCheck(CrabUtilitiesVelocity plugin, CommandSource source, boolean download) {
        UpdateService svc = plugin.getUpdateService();
        if (svc == null) {
            source.sendMessage(CrabMessages.error("Update service is disabled."));
            return 0;
        }
        source.sendMessage(CrabMessages.text(
                download ? "Checking and downloading..." : "Checking for updates..."));
        plugin.getServer().getScheduler().buildTask(plugin, () ->
                svc.runCheck(download, source::sendMessage)
        ).schedule();
        return 1;
    }

    private static void sendStatus(CrabUtilitiesVelocity plugin, CommandSource source) {
        UpdateService svc = plugin.getUpdateService();
        if (svc == null) {
            source.sendMessage(CrabMessages.error("Update service is disabled."));
            return;
        }
        svc.sendStatus(source, "CrabUtilities (Velocity) update status");
    }
}
