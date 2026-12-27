package crabcraft.net.crabUtilities.velocity.moderation;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record Punishment(int id, UUID uuid, String player, String type, String reason, String staff,
                         long createdAt, Long expiresAt, String ipAddress, String removedBy,
                         Long removedAt, String removalReason, List<UUID> banUuids) {

    public boolean ipBan() {
        return ipAddress != null;
    }

    public boolean active() {
        return removedAt == null && !type.equals("kick")
                && (expiresAt == null || expiresAt > Instant.now().getEpochSecond());
    }
}
