package crabcraft.net.crabUtilities.settings;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

/**
 * Immutable snapshot of one player's configurable preferences.
 *
 * <p>The JSON round-trip is forward-compatible (unknown keys are ignored,
 * missing keys fall back to the defaults below) and is the on-the-wire shape
 * shared with the Velocity proxy, which owns the canonical copy in Postgres.
 *
 * <p>Defaults: phantoms {@link PhantomMode#OFF} (no spawn, no attack), mention
 * pings ON, private messages accepted, locator bar OFF, and bingo messages ON.
 */
public record PlayerSettings(PhantomMode phantomMode, boolean mentionPings, boolean acceptMessages,
                             boolean locatorBar, boolean bingoMessages, boolean coordinateHud,
                             boolean showPrefix) {

    public static final PhantomMode DEFAULT_PHANTOM_MODE = PhantomMode.OFF;
    public static final boolean DEFAULT_MENTION_PINGS = true;
    public static final boolean DEFAULT_ACCEPT_MESSAGES = true;
    public static final boolean DEFAULT_LOCATOR_BAR = false;
    public static final boolean DEFAULT_BINGO_MESSAGES = true;
    public static final boolean DEFAULT_COORDINATE_HUD = false;
    public static final boolean DEFAULT_SHOW_PREFIX = true;

    public static final PlayerSettings DEFAULTS =
            new PlayerSettings(DEFAULT_PHANTOM_MODE, DEFAULT_MENTION_PINGS,
                    DEFAULT_ACCEPT_MESSAGES, DEFAULT_LOCATOR_BAR, DEFAULT_BINGO_MESSAGES,
                    DEFAULT_COORDINATE_HUD, DEFAULT_SHOW_PREFIX);

    public PlayerSettings {
        if (phantomMode == null) phantomMode = DEFAULT_PHANTOM_MODE;
    }

    public PlayerSettings withPhantomMode(PhantomMode mode) {
        return new PlayerSettings(mode, mentionPings, acceptMessages, locatorBar, bingoMessages, coordinateHud, showPrefix);
    }

    public PlayerSettings withMentionPings(boolean value) {
        return new PlayerSettings(phantomMode, value, acceptMessages, locatorBar, bingoMessages, coordinateHud, showPrefix);
    }

    public PlayerSettings withAcceptMessages(boolean value) {
        return new PlayerSettings(phantomMode, mentionPings, value, locatorBar, bingoMessages, coordinateHud, showPrefix);
    }

    public PlayerSettings withLocatorBar(boolean value) {
        return new PlayerSettings(phantomMode, mentionPings, acceptMessages, value, bingoMessages, coordinateHud, showPrefix);
    }

    public PlayerSettings withBingoMessages(boolean value) {
        return new PlayerSettings(phantomMode, mentionPings, acceptMessages, locatorBar, value, coordinateHud, showPrefix);
    }

    public PlayerSettings withCoordinateHud(boolean value) {
        return new PlayerSettings(phantomMode, mentionPings, acceptMessages, locatorBar, bingoMessages, value, showPrefix);
    }

    public PlayerSettings withShowPrefix(boolean value) {
        return new PlayerSettings(phantomMode, mentionPings, acceptMessages, locatorBar, bingoMessages, coordinateHud, value);
    }

    public JsonObject toJson() {
        JsonObject obj = new JsonObject();
        obj.addProperty("phantoms", phantomMode.id());
        obj.addProperty("mentionPings", mentionPings);
        obj.addProperty("acceptMessages", acceptMessages);
        obj.addProperty("locatorBar", locatorBar);
        obj.addProperty("bingoMessages", bingoMessages);
        obj.addProperty("coordinateHud", coordinateHud);
        obj.addProperty("showPrefix", showPrefix);
        return obj;
    }

    /**
     * Parses a stored settings object, defaulting any absent field. Tolerant of
     * the legacy phantom boolean format ({@code {"phantoms": true|false}}) as
     * well as the current string-mode format. Never throws on missing keys.
     */
    public static PlayerSettings fromJson(JsonObject obj) {
        if (obj == null) {
            return DEFAULTS;
        }
        return new PlayerSettings(
                parsePhantomMode(obj.get("phantoms")),
                parseBool(obj.get("mentionPings"), DEFAULT_MENTION_PINGS),
                parseBool(obj.get("acceptMessages"), DEFAULT_ACCEPT_MESSAGES),
                parseBool(obj.get("locatorBar"), DEFAULT_LOCATOR_BAR),
                parseBool(obj.get("bingoMessages"), DEFAULT_BINGO_MESSAGES),
                parseBool(obj.get("coordinateHud"), DEFAULT_COORDINATE_HUD),
                parseBool(obj.get("showPrefix"), DEFAULT_SHOW_PREFIX));
    }

    private static PhantomMode parsePhantomMode(JsonElement element) {
        if (element == null || !element.isJsonPrimitive()) {
            return DEFAULT_PHANTOM_MODE;
        }
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (primitive.isBoolean()) {
            return primitive.getAsBoolean() ? PhantomMode.ON : PhantomMode.OFF;
        }
        return PhantomMode.fromId(primitive.getAsString());
    }

    private static boolean parseBool(JsonElement element, boolean fallback) {
        if (element == null || !element.isJsonPrimitive()) {
            return fallback;
        }
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        return primitive.isBoolean() ? primitive.getAsBoolean() : fallback;
    }
}
