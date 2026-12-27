package crabcraft.net.crabUtilities.media.command;

import java.util.List;

public final class MediaCommandRegressionTest {
  public static void main(String[] args) {
    var actions = List.of("create", "edit", "clear");
    for (MediaCommand command : List.of(MediaCommand.DISC, MediaCommand.HORN)) {
      check("crabutilities.media.create".equals(command.permission()), "missing command permission");
      check(command.suggestions(true).equals(actions), "missing media action");
      check(command.suggestions(true, "E").equals(List.of("edit")), "action prefix ignored");
      check(command.suggestions(false).isEmpty(), "suggested an unavailable action");
      check(command.suggestions(true, "clear", "").isEmpty(), "unexpected second argument");
    }

    var cd = MediaCommand.CD;
    check(cd.permission() == null && cd.suggestions(false).equals(List.of("help")), "help unavailable");
    check(cd.suggestions(true, "h").equals(List.of("help", "horn")), "shortcut prefix ignored");
    check(cd.suggestions(true, "Horn", "").equals(actions), "missing horn shortcuts");
    check(cd.suggestions(false, "horn", "").isEmpty(), "suggested restricted horn shortcuts");
    check(cd.suggestions(true, "create", "").isEmpty(), "unexpected shortcut argument");
  }

  private static void check(boolean condition, String message) {
    if (!condition) throw new AssertionError(message);
  }
}
