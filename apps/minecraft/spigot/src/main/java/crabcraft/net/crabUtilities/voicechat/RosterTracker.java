package crabcraft.net.crabUtilities.voicechat;

import crabcraft.net.crabUtilities.CrabUtilities;
import crabcraft.net.crabUtilities.PaperVanishManager;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * Tracks which cross-server players are in which group, across all
 * backends, by applying delta messages from Redis. When the roster
 * changes, drives {@link SvcPacketSender} to update the relevant
 * local clients so cross-server members appear in the SVC GUI roster.
 *
 * <p>Skin rendering relies on the existing tab-list sync (a separate
 * plugin) populating each receiving client's {@code playerInfoMap}.
 * SVC's {@code GameProfileUtils.getSkin} reads from there and renders
 * the real skin; a missing entry falls back to the default Steve/Alex.
 *
 * <p>Each entry carries a {@code lastSeenAt} timestamp updated on
 * every {@code ROSTER_JOIN} (the publisher re-broadcasts every 30 s).
 * A periodic sweep drops entries that haven't been refreshed in 90 s,
 * which catches the case where a player's home backend crashed or
 * shut down without firing a clean {@code ROSTER_LEAVE}.
 */
class RosterTracker {

    /** Drop entries that haven't been re-broadcast within this window. */
    static final long ENTRY_TIMEOUT_MS = 90_000L;

    private final CrabUtilities plugin;
    private final SvcPacketSender svcPackets;
    private final Supplier<String> thisBackend;
    private final Logger logger;
    private final Consumer<UUID> invalidateSpeaker;
    private volatile boolean closed;

    /** A player's previous audience matters even when vanishing and changing groups together. */
    private final Map<UUID, RemoteMember> remoteByPlayer = new ConcurrentHashMap<>();

    RosterTracker(CrabUtilities plugin, SvcPacketSender svcPackets,
                  Supplier<String> thisBackend, Logger logger, Consumer<UUID> invalidateSpeaker) {
        this.plugin = plugin;
        this.svcPackets = svcPackets;
        this.thisBackend = thisBackend;
        this.logger = logger;
        this.invalidateSpeaker = invalidateSpeaker;
    }

    /* ----------------------- Inbound from Redis ----------------------- */

    void onLifecycleMessage(String message) {
        if (closed || message == null || message.isEmpty()) return;
        // Mutate the roster and send its client packets in the same ordered
        // task. Otherwise a queued removal can erase a newer join or catch-up.
        Bukkit.getScheduler().runTask(plugin, () -> applyLifecycleMessage(message));
    }

    private void applyLifecycleMessage(String message) {
        if (closed) return;
        int sep = message.indexOf(VoiceMessages.SEP);
        String op = sep < 0 ? message : message.substring(0, sep);
        switch (op) {
            case VoiceMessages.OP_ROSTER_JOIN, VoiceMessages.OP_ROSTER_JOIN_VANISHED -> handleJoin(message);
            case VoiceMessages.OP_ROSTER_LEAVE -> handleLeave(message);
            default -> {}
        }
    }

    private void handleJoin(String message) {
        VoiceMessages.RosterJoin join = VoiceMessages.decodeRosterJoin(message);
        if (join == null) return;
        String backend = thisBackend.get();
        if (backend.isEmpty() || backend.equals(join.backend())) return;
        if (Bukkit.getPlayer(join.playerId()) != null) {
            onLocalConnect(join.playerId());
            return;
        }

        long now = System.currentTimeMillis();
        RemoteMember existing = remoteByPlayer.get(join.playerId());
        if (existing != null && (!existing.join().groupId().equals(join.groupId())
                || !existing.join().route().equals(join.route()))) {
            invalidateSpeaker.accept(join.playerId());
        }
        if (existing != null && existing.join().equals(join)) {
            remoteByPlayer.put(join.playerId(), new RemoteMember(join, now, existing.viewers()));
            return;
        }
        RemoteMember member = new RemoteMember(join, now, join.vanished() ? new HashSet<>() : Set.of());
        remoteByPlayer.put(join.playerId(), member);
        logger.info("Roster join: " + join.name() + " (" + join.playerId()
                + ") in group " + join.groupId() + " from backend '" + join.backend() + "'");

        for (Player viewer : Bukkit.getOnlinePlayers()) {
            sendMemberTo(viewer, member, existing);
        }
    }

    private void handleLeave(String message) {
        VoiceMessages.RosterLeave leave = VoiceMessages.decodeRosterLeave(message);
        if (leave == null) return;
        String backend = thisBackend.get();
        if (backend.isEmpty() || backend.equals(leave.backend())) return;

        // Only the exact route that owns the tracked entry may remove it. On a
        // server hop the origin's ROSTER_LEAVE can be delayed (async publish
        // under tick lag) and arrive after the destination's ROSTER_JOIN;
        // honoring it here would evict a member who is still in the group.
        RemoteMember removed = remoteByPlayer.get(leave.playerId());
        if (removed == null || !removed.join().groupId().equals(leave.groupId())
                || !removed.join().route().equals(leave.route())
                || !remoteByPlayer.remove(leave.playerId(), removed)) return;
        invalidateSpeaker.accept(leave.playerId());
        removeMemberFromLocalListeners(removed);
    }

    /**
     * Drops entries whose last {@code ROSTER_JOIN} re-broadcast was
     * more than {@link #ENTRY_TIMEOUT_MS} ago. This catches the case
     * where a backend crashed or restarted without firing
     * {@code ROSTER_LEAVE}, leaving "ghost" members in the local GUI
     * showing as a default Steve head (because the offline player is
     * also gone from {@code playerInfoMap}).
     */
    void sweepStaleEntries() {
        long now = System.currentTimeMillis();
        for (RemoteMember removed : remoteByPlayer.values()) {
            VoiceMessages.RosterJoin join = removed.join();
            if (now - removed.lastSeenAt() <= ENTRY_TIMEOUT_MS
                    || !remoteByPlayer.remove(join.playerId(), removed)) continue;
            logger.info("Roster sweep: dropping stale " + join.name()
                    + " (" + join.playerId() + ") from group " + join.groupId()
                    + " — no re-broadcast from backend '" + join.backend()
                    + "' in " + (ENTRY_TIMEOUT_MS / 1000) + "s");
            invalidateSpeaker.accept(join.playerId());
            removeMemberFromLocalListeners(removed);
        }
    }

    /** Native SVC now owns this player; discard their previous remote entry. */
    void onLocalConnect(UUID playerId) {
        remoteByPlayer.remove(playerId);
    }

    /**
     * When a local player's voice connection comes up, send them the
     * full current cross-server roster across every group. This is what
     * makes the join-group GUI show cross-server members BEFORE the
     * player has joined any group.
     */
    void catchUpNewLocalConnection(Player joiner) {
        for (RemoteMember member : remoteByPlayer.values()) {
            sendMemberTo(joiner, member, member);
        }
    }

    /* ----------------------- Internals ----------------------- */

    /** Recheck local permission changes without waiting for a remote roster update. */
    void reconcileVisibility() {
        var vanished = remoteByPlayer.values().stream().filter(m -> m.join().vanished()).toList();
        if (vanished.isEmpty()) return;
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            boolean allowed = PaperVanishManager.canSeeVanished(viewer);
            for (RemoteMember member : vanished) {
                if (allowed != member.visibleTo(viewer)) sendMemberTo(viewer, member, member);
            }
        }
        for (RemoteMember member : vanished) {
            member.viewers().removeIf(id -> Bukkit.getPlayer(id) == null);
        }
    }

    private void removeMemberFromLocalListeners(RemoteMember member) {
        // Never strip state for a player who is live on this backend: that
        // happens when a cross-server member hops HERE and their old
        // backend's ROSTER_LEAVE lands after they connected. SVC's native
        // PlayerState is authoritative for local players, and a fake
        // remove_state would wipe it on every client with no repair path.
        if (Bukkit.getPlayer(member.join().playerId()) != null) return;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (member.visibleTo(p)) svcPackets.sendRemove(p, member.join().playerId());
        }
    }

    private void sendMemberTo(Player recipient, RemoteMember member, RemoteMember previous) {
        VoiceMessages.RosterJoin join = member.join();
        // Same rule as removal: never fake state for a live local player.
        if (Bukkit.getPlayer(join.playerId()) != null) return;
        if (join.vanished()) {
            if (!PaperVanishManager.canSeeVanished(recipient)) {
                if (previous != null && previous.visibleTo(recipient)) {
                    svcPackets.sendRemove(recipient, join.playerId());
                    member.viewers().remove(recipient.getUniqueId());
                }
                return;
            }
            member.viewers().add(recipient.getUniqueId());
        }
        svcPackets.sendState(recipient, join.playerId(), join.name(), join.groupId());
    }

    /** Tear down everything we've sent to local clients (called on plugin shutdown). */
    void shutdown() {
        closed = true;
        remoteByPlayer.values().forEach(this::removeMemberFromLocalListeners);
        remoteByPlayer.clear();
    }

    private record RemoteMember(VoiceMessages.RosterJoin join, long lastSeenAt, Set<UUID> viewers) {
        boolean visibleTo(Player viewer) {
            return !join.vanished() || viewers.contains(viewer.getUniqueId());
        }
    }
}
