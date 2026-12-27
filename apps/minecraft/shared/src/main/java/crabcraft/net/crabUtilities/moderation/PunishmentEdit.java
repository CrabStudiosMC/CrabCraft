package crabcraft.net.crabUtilities.moderation;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

/** Only the fields displayed by Paper cross the proxy boundary. */
public final class PunishmentEdit {
    public static final String CHANNEL = "crabcraft:punishment_edit";
    public static final int MAX_REASON = 512;
    public static final int MAX_DURATION = 100;
    public static final int PAGE_SIZE = 4;
    public static final int MAX_OPEN_BYTES = 30_000;
    public static final Duration LIFETIME = Duration.ofMinutes(5);
    private static final Gson GSON = new Gson();

    private PunishmentEdit() {}

    public record Open(UUID token, int id, String player, String type, String reason, String remaining,
                       History history) {}
    public record History(int page, boolean hasNext, List<Entry> entries) {}
    public record Entry(int id, String type, String status, String reason, String staff, String date,
                        String expiry, String removedBy, String removedAt, String removalReason,
                        boolean canEdit, boolean canUndo) {}
    public record Save(UUID token, String reason, String duration, String action, int index) {
        public Save(UUID token, String reason, String duration) {
            this(token, reason, duration, "save", -1);
        }
    }

    public static byte[] encode(Object message) {
        return GSON.toJson(message).getBytes(StandardCharsets.UTF_8);
    }

    public static <T> T decode(byte[] message, Class<T> type) {
        if (message.length > (type == Open.class ? MAX_OPEN_BYTES : 8192)) return null;
        try {
            return GSON.fromJson(new String(message, StandardCharsets.UTF_8), type);
        } catch (JsonParseException | IllegalArgumentException invalid) {
            return null;
        }
    }
}
