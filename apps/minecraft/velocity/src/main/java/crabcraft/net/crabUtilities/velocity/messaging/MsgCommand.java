package crabcraft.net.crabUtilities.velocity.messaging;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import crabcraft.net.crabUtilities.velocity.CrabUtilitiesVelocity;
import crabcraft.net.crabUtilities.velocity.staffchat.StaffChatManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

import java.util.List;

public final class MsgCommand {

    static final List<String> COMMAND_NAMES = List.of(
            "msg", "message", "tell", "whisper", "w", "dm");

    private MsgCommand() {}

    public static void register(CrabUtilitiesVelocity plugin) {
        plugin.registerCommand(buildNode(plugin, COMMAND_NAMES.getFirst()),
                COMMAND_NAMES.subList(1, COMMAND_NAMES.size()).toArray(String[]::new));
        plugin.getServer().getEventManager().register(plugin, new MsgCommandTreeListener(plugin));

        plugin.registerCommand(BrigadierCommand.literalArgumentBuilder("sctoggle")
                .requires(source -> source instanceof Player && source.hasPermission(StaffChatManager.PERMISSION))
                .executes(ctx -> {
                    var player = (Player) ctx.getSource();
                    boolean enabled = plugin.getStaffChatManager().toggle(player.getUniqueId());
                    plugin.getMessageManager().deliver(player, status("Staff chat", enabled));
                    return 1;
                }).build());
        plugin.registerCommand(BrigadierCommand.literalArgumentBuilder("socialspy")
                .requires(source -> source instanceof Player && source.hasPermission(MessageManager.SOCIALSPY_PERMISSION))
                .executes(ctx -> {
                    var player = (Player) ctx.getSource();
                    player.sendMessage(status("Social spy", plugin.getMessageManager().toggleSpy(player.getUniqueId())));
                    return 1;
                }).build(), "sspy");
    }

    private static Component status(String label, boolean enabled) {
        return enabled ? Component.text(label + " enabled.", NamedTextColor.GREEN)
                : Component.text(label + " disabled.", NamedTextColor.RED);
    }

    static LiteralCommandNode<CommandSource> buildNode(
            CrabUtilitiesVelocity plugin, String commandName) {
        return BrigadierCommand.literalArgumentBuilder(commandName)
                .then(BrigadierCommand.requiredArgumentBuilder("target", StringArgumentType.string())
                        .suggests(PlayerLookup.playerSuggestions(plugin))
                        .then(BrigadierCommand.requiredArgumentBuilder(
                                        "message", StringArgumentType.greedyString())
                                .executes(ctx -> {
                                    CommandSource source = ctx.getSource();
                                    String targetName = ctx.getArgument("target", String.class);
                                    String message = ctx.getArgument("message", String.class);

                                    return plugin.getMessageManager().sendToName(
                                            source, targetName, Component.text(message)) ? 1 : 0;
                                })
                        )
                )
                .executes(ctx -> {
                    ctx.getSource().sendMessage(Component.text(
                            "Usage: /" + commandName + " <player> <message>",
                            NamedTextColor.RED));
                    return 0;
                })
                .build();
    }
}
