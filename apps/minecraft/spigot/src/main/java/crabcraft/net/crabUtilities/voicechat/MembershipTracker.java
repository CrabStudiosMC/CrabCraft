package crabcraft.net.crabUtilities.voicechat;

import de.maxhenkel.voicechat.api.events.PlayerDisconnectedEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Publish immutable local rosters on membership changes. Audio readers reuse them for every frame. */
final class MembershipTracker {
    private final Map<UUID, Set<UUID>> groupMembers = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> playerGroups = new HashMap<>();

    /** SVC can move directly between groups without a leave event. */
    synchronized UUID setLocalGroup(UUID playerId, UUID groupId) {
        UUID previous = playerGroups.get(playerId);
        if (Objects.equals(previous, groupId)) return previous;
        if (previous != null) {
            Set<UUID> remaining = new HashSet<>(groupMembers.get(previous));
            remaining.remove(playerId);
            if (remaining.isEmpty()) groupMembers.remove(previous);
            else groupMembers.put(previous, Set.copyOf(remaining));
        }
        if (groupId == null) {
            playerGroups.remove(playerId);
        } else {
            playerGroups.put(playerId, groupId);
            Set<UUID> members = new HashSet<>(getLocalMembers(groupId));
            members.add(playerId);
            groupMembers.put(groupId, Set.copyOf(members));
        }
        return previous;
    }

    void onPlayerDisconnect(PlayerDisconnectedEvent event) {
        setLocalGroup(event.getPlayerUuid(), null);
    }

    Set<UUID> getLocalMembers(UUID groupId) {
        return groupMembers.getOrDefault(groupId, Set.of());
    }

    synchronized UUID getLocalGroupOf(UUID playerId) {
        return playerGroups.get(playerId);
    }
}
