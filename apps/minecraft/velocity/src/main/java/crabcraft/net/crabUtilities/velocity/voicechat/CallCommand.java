package crabcraft.net.crabUtilities.velocity.voicechat;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import crabcraft.net.crabUtilities.velocity.CrabUtilitiesVelocity;
import crabcraft.net.crabUtilities.velocity.messaging.PlayerLookup;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/** Registers the network-wide player voice-call command. */
public final class CallCommand {
    private CallCommand() {}

    public static void register(CrabUtilitiesVelocity plugin) {
        plugin.registerCommand(BrigadierCommand.literalArgumentBuilder("call")
                .then(answer(plugin, "accept", CallManager::accept))
                .then(answer(plugin, "decline", CallManager::decline))
                .then(BrigadierCommand.requiredArgumentBuilder("target", StringArgumentType.string())
                        .suggests(PlayerLookup.playerSuggestions(plugin))
                        .executes(ctx -> {
                            if (!(ctx.getSource() instanceof Player caller)) return playerOnly(ctx.getSource());
                            var target = PlayerLookup.resolve(plugin, ctx.getArgument("target", String.class));
                            if (target.isEmpty()) return error(caller, "Player not found or not online.");
                            var manager = plugin.getCallManager();
                            if (manager == null) return unavailable(caller);
                            manager.invite(caller, target.get());
                            return 1;
                        }))
                .executes(ctx -> error(ctx.getSource(), "Usage: /call <player>"))
                .build());
    }

    @FunctionalInterface
    private interface Answer {
        void respond(CallManager manager, Player player, String token);
    }

    private static LiteralArgumentBuilder<CommandSource> answer(CrabUtilitiesVelocity plugin, String name, Answer answer) {
        return BrigadierCommand.literalArgumentBuilder(name)
                .then(BrigadierCommand.requiredArgumentBuilder("token", StringArgumentType.word())
                        .executes(ctx -> {
                            if (!(ctx.getSource() instanceof Player player)) return playerOnly(ctx.getSource());
                            var manager = plugin.getCallManager();
                            if (manager == null) return unavailable(player);
                            answer.respond(manager, player, ctx.getArgument("token", String.class));
                            return 1;
                        }));
    }

    private static int playerOnly(CommandSource source) {
        return error(source, "Only players can use /call.");
    }

    private static int unavailable(Player player) {
        return error(player, "Voice calls are not available right now.");
    }

    private static int error(CommandSource source, String message) {
        source.sendMessage(Component.text(message, NamedTextColor.RED));
        return 0;
    }
}
