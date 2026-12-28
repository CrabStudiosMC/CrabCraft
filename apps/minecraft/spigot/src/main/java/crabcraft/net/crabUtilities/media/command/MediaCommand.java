package crabcraft.net.crabUtilities.media.command;

import crabcraft.net.crabUtilities.CrabMessages;
import crabcraft.net.crabUtilities.media.MediaFeature;
import crabcraft.net.crabUtilities.media.dialog.MediaDialog;
import crabcraft.net.crabUtilities.media.item.PlayableItemWriter;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Locale;

/** The same create/edit/clear actions back /disc, /horn and the /cd shortcuts. */
public enum MediaCommand implements BasicCommand {
  DISC, HORN, CD;

  private static final String CREATE = "crabutilities.media.create";
  private static final List<String> ACTIONS = List.of("create", "edit", "clear");
  private static final List<String> SHORTCUTS = List.of("help", "create", "edit", "clear", "horn");

  @Override public @Nullable String permission() {
    return this == CD ? null : CREATE;
  }

  @Override public void execute(@NotNull CommandSourceStack source, @NotNull String[] args) {
    CommandSender sender = source.getSender();
    String action = args.length == 0 ? "create" : args[0].toLowerCase(Locale.ROOT);
    boolean horn = this == HORN;
    if (this == CD) {
      if (args.length == 0 || !SHORTCUTS.contains(action)) {
        sender.sendMessage(CrabMessages.error("Usage: /cd <create|edit|clear|horn|help>"));
        return;
      }
      if (action.equals("help")) {
        sendHelp(sender);
        return;
      }
      horn = action.equals("horn");
      if (horn) action = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "create";
    }

    var messages = MediaFeature.get().getMessages();
    if (!(sender instanceof Player player)) {
      sender.sendMessage(messages.component("error.command.cant-perform"));
    } else if (!player.hasPermission(CREATE)) {
      player.sendMessage(messages.component("error.command.no-permission"));
    } else if (action.equals("clear")) {
      if (horn) PlayableItemWriter.clearHorn(player);
      else PlayableItemWriter.clearDisc(player);
    } else {
      MediaDialog.open(player, horn, action.equals("edit"));
    }
  }

  private static void sendHelp(CommandSender sender) {
    var messages = MediaFeature.get().getMessages();
    sender.sendMessage(messages.component("command.help.messages.header"));
    if (!sender.hasPermission(CREATE)) return;
    for (String prefix : List.of("command.", "command.horn.")) {
      for (String action : ACTIONS) {
        String key = prefix + action;
        sender.sendMessage(messages.component(key + ".syntax")
          .append(CrabMessages.muted(" — ")).append(messages.component(key + ".description")));
      }
    }
  }

  @Override public @NotNull Collection<String> suggest(@NotNull CommandSourceStack source, @NotNull String[] args) {
    return suggestions(source.getSender().hasPermission(CREATE), args);
  }

  List<String> suggestions(boolean canCreate, String... args) {
    List<String> options;
    if (this == CD && args.length <= 1) {
      options = canCreate ? SHORTCUTS : List.of("help");
    } else {
      if (!canCreate) return List.of();
      boolean hornShortcut = this == CD && args.length == 2 && args[0].equalsIgnoreCase("horn");
      if (args.length > 1 && !hornShortcut) return List.of();
      options = ACTIONS;
    }
    String prefix = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
    return options.stream().filter(s -> s.startsWith(prefix)).toList();
  }
}
