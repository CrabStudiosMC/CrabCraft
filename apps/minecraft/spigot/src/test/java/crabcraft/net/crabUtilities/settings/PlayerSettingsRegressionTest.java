package crabcraft.net.crabUtilities.settings;

import com.google.gson.JsonParser;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

public final class PlayerSettingsRegressionTest {
    public static void main(String[] args) {
        var defaults = PlayerSettings.DEFAULTS;
        check(!defaults.coordinateHud(), "HUD must be opt-in");
        check(defaults.showPrefix(), "existing players should keep their prefix");
        var hidden = defaults.withShowPrefix(false).withMentionPings(false).withAcceptMessages(false)
                .withPhantomMode(PhantomMode.SAFE).withLocatorBar(true).withBingoMessages(false).withCoordinateHud(true);
        check(!hidden.showPrefix() && PlayerSettings.fromJson(hidden.toJson()).equals(hidden),
                "another preference or a reconnect revealed a hidden prefix");
        var settings = defaults.withCoordinateHud(true).withPhantomMode(PhantomMode.SAFE);
        check(PlayerSettings.fromJson(settings.toJson()).equals(settings), "settings wire format changed");
        check(PlayerSettings.fromJson(JsonParser.parseString("{\"phantoms\":true}").getAsJsonObject())
                .equals(defaults.withPhantomMode(PhantomMode.ON)), "legacy phantom or missing field defaults changed");

        var display = new CoordinateHudManager.Display();
        var plain = PlainTextComponentSerializer.plainText();
        var first = display.update(-1, 75, 20, 0);
        check(plain.serialize(first).equals("-1 75 20 (S)"), "incorrect initial coordinates");
        int sends = 1;
        for (int i = 1; i < 600; i++) {
            var message = display.update(-1, 75, 20, 1);
            if (message == null) continue;
            check(message == first, "stationary HUD rebuilt an unchanged component");
            sends++;
        }
        check(sends == 60, "stationary HUD sent " + sends + " updates over a minute");
        check(plain.serialize(display.update(-2, 75, 20, 0)).equals("-2 75 20 (S)"), "movement delayed");
        check(plain.serialize(display.update(-2, 75, 20, -90)).endsWith("(E)"), "negative yaw");
        check(plain.serialize(display.update(-2, 75, 20, 135)).endsWith("(NW)"), "diagonal direction");
        check(plain.serialize(display.update(-2, 75, 20, 720)).endsWith("(S)"), "wrapped direction");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
