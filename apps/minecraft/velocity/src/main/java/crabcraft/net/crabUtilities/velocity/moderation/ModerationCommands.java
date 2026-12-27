package crabcraft.net.crabUtilities.velocity.moderation;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.LiteralMessage;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import crabcraft.net.crabUtilities.velocity.CrabUtilitiesVelocity;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import static com.velocitypowered.api.command.BrigadierCommand.literalArgumentBuilder;
import static com.velocitypowered.api.command.BrigadierCommand.requiredArgumentBuilder;

public final class ModerationCommands {
    private ModerationCommands() {}

    public static void register(CrabUtilitiesVelocity plugin) {
        var manager = plugin.getServer().getCommandManager();
        for (String name : List.of("warn", "kick", "ban", "banip", "tempban", "tempbanip",
                "mute", "tempmute", "unwarn", "unban", "unbanip", "unmute", "history", "editpunishment", "maintenance")) {
            Command<CommandSource> run = context -> {
                // Preserve the original text for compound durations and multi-word reasons.
                int start = context.getNodes().getFirst().getRange().getEnd();
                plugin.getModeration().dispatch(context.getSource(), name, context.getInput().substring(start).strip());
                return Command.SINGLE_SUCCESS;
            };
            var root = literalArgumentBuilder(name)
                    .requires(source -> source.hasPermission("crabutilities." + name))
                    .executes(run);
            if (name.equals("maintenance")) {
                root.then(requiredArgumentBuilder("mode", StringArgumentType.word())
                        .suggests((ctx, builder) -> suggest(builder, Stream.of("on", "off", "status")))
                        .executes(run));
            } else if (name.equals("editpunishment")) {
                root.then(requiredArgumentBuilder("id", StringArgumentType.greedyString())
                        .suggests((ctx, builder) -> ids(plugin, builder))
                        .executes(run));
            } else {
                var player = requiredArgumentBuilder("player", StringArgumentType.word())
                        .suggests((ctx, builder) -> players(plugin, name, ctx.getSource(), builder))
                        .executes(run);
                var reason = requiredArgumentBuilder("reason", StringArgumentType.greedyString()).executes(run);
                if (name.startsWith("temp")) {
                    // The first word can be a complete duration or the start of "1 day 30 minutes".
                    reason.suggests((ctx, builder) -> suggest(builder,
                            PunishmentDuration.completions(ctx.getArgument("duration", String.class) + " ",
                                    builder.getRemaining())));
                    player.then(requiredArgumentBuilder("duration", StringArgumentType.word())
                            .suggests((ctx, builder) -> suggest(builder,
                                    PunishmentDuration.completions("", builder.getRemaining())))
                            .executes(run).then(reason));
                } else if (!name.equals("history")) {
                    player.then(reason);
                }
                root.then(player);
            }
            var command = new BrigadierCommand(root.build());
            manager.register(manager.metaBuilder(command).plugin(plugin).build(), command);
        }
    }

    private static CompletableFuture<Suggestions> players(CrabUtilitiesVelocity plugin, String command,
                                                           CommandSource source, SuggestionsBuilder builder) {
        // Punishment lookup accepts account names, never nicknames.
        var online = plugin.getVanishManager().visiblePlayers().stream()
                .filter(player -> command.equals("history") || !player.equals(source)).map(Player::getUsername);
        String prefix = builder.getRemainingLowerCase();
        var offline = plugin.getModeration().suggestions(command)
                .filter(p -> p.player().toLowerCase(Locale.ROOT).startsWith(prefix))
                .filter(p -> plugin.getServer().getPlayer(p.uuid()).isEmpty()
                        && plugin.getServer().getPlayer(p.player()).isEmpty())
                .map(Punishment::player);
        return suggest(builder, Stream.concat(online, offline));
    }

    private static CompletableFuture<Suggestions> ids(CrabUtilitiesVelocity plugin, SuggestionsBuilder builder) {
        String prefix = builder.getRemaining().startsWith("#") ? "#" : "";
        plugin.getModeration().suggestions("editpunishment").forEach(p -> {
            String id = prefix + p.id();
            if (id.startsWith(builder.getRemaining())) {
                builder.suggest(id, new LiteralMessage(p.player() + " · " + (p.ipBan() ? "IP ban" : p.type())));
            }
        });
        return builder.buildFuture();
    }

    private static CompletableFuture<Suggestions> suggest(SuggestionsBuilder builder, Stream<String> options) {
        String prefix = builder.getRemainingLowerCase();
        options.filter(value -> value.toLowerCase(Locale.ROOT).startsWith(prefix))
                .distinct().limit(50).forEach(builder::suggest);
        return builder.buildFuture();
    }
}
