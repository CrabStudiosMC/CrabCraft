package crabcraft.net.crabUtilities.velocity.voicechat;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import crabcraft.net.crabUtilities.velocity.CrabUtilitiesVelocity;
import crabcraft.net.crabUtilities.velocity.messaging.PlayerLookup;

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
                            if (!(ctx.getSource() instanceof Player caller)) {
                                return error(plugin, ctx.getSource(), "players-only");
                            }
                            var target = PlayerLookup.resolve(plugin, ctx.getArgument("target", String.class));
                            if (target.isEmpty()) return error(plugin, caller, "player-not-found");
                            var manager = plugin.getCallManager();
                            if (manager == null) return error(plugin, caller, "unavailable");
                            manager.invite(caller, target.get());
                            return 1;
                        }))
                .executes(ctx -> error(plugin, ctx.getSource(), "usage"))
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
                            if (!(ctx.getSource() instanceof Player player)) {
                                return error(plugin, ctx.getSource(), "players-only");
                            }
                            var manager = plugin.getCallManager();
                            if (manager == null) return error(plugin, player, "unavailable");
                            answer.respond(manager, player, ctx.getArgument("token", String.class));
                            return 1;
                        }));
    }

    private static int error(CrabUtilitiesVelocity plugin, CommandSource source, String key) {
        source.sendMessage(plugin.getConfig().messages().render("voice-calls." + key));
        return 0;
    }
}
