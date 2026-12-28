package crabcraft.net.crabUtilities.voicechat;

import crabcraft.net.crabUtilities.CrabUtilities;
import crabcraft.net.crabUtilities.redis.RedisPools;
import crabcraft.net.crabUtilities.redis.RedisSubscription;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Separate Redis subscriptions for voice packets and control messages. Audio publishes stay ordered. */
class RedisVoiceBus {

    private static final String UPSERT_GROUP_SCRIPT = """
            redis.call('HSET', KEYS[1], ARGV[1], ARGV[2])
            if ARGV[3] == '1' then
                redis.call('SADD', KEYS[2], ARGV[1])
            else
                redis.call('SREM', KEYS[2], ARGV[1])
            end
            redis.call('PUBLISH', KEYS[3], ARGV[4])
            return 1
            """;

    private static final String SET_PLAYER_GROUP_SCRIPT = """
            if redis.call('GET', KEYS[5]) ~= ARGV[6] then
                return -1
            end
            local callTarget = redis.call('GET', KEYS[6])
            if callTarget and string.sub(callTarget, 1, 37) ~= ARGV[1] .. ARGV[9] then
                return -2
            end
            local definition = redis.call('HGET', KEYS[2], ARGV[1])
            local registryChanged = definition ~= ARGV[7]
            redis.call('HSET', KEYS[2], ARGV[1], ARGV[7])
            if ARGV[8] == '1' then
                redis.call('SADD', KEYS[3], ARGV[1])
            else
                redis.call('SREM', KEYS[3], ARGV[1])
            end
            if definition ~= ARGV[7] then
                redis.call('PUBLISH', KEYS[4], ARGV[4] .. ARGV[1])
            end
            local old = redis.call('GET', KEYS[1])
            if old and old ~= ARGV[1] then
                local oldMembers = ARGV[3] .. old
                redis.call('SREM', oldMembers, ARGV[2])
                if redis.call('SCARD', oldMembers) == 0
                        and redis.call('SISMEMBER', KEYS[3], old) == 0 then
                    if redis.call('HDEL', KEYS[2], old) > 0 then
                        registryChanged = true
                    end
                    redis.call('PUBLISH', KEYS[4], ARGV[4] .. old)
                end
            end
            redis.call('SETEX', KEYS[1], ARGV[5], ARGV[1])
            redis.call('SADD', ARGV[3] .. ARGV[1], ARGV[2])
            if registryChanged then
                return 1
            end
            return 0
            """;

    private static final String CLEAR_PLAYER_GROUP_SCRIPT = """
            if redis.call('GET', KEYS[5]) ~= ARGV[4] then
                return -1
            end
            if redis.call('GET', KEYS[6]) then
                return -2
            end
            local registryChanged = 0
            local old = redis.call('GET', KEYS[1])
            if not old and ARGV[5] ~= '' then
                old = ARGV[5]
            end
            redis.call('DEL', KEYS[1])
            if old then
                local oldMembers = ARGV[2] .. old
                redis.call('SREM', oldMembers, ARGV[1])
                if redis.call('SCARD', oldMembers) == 0
                        and redis.call('SISMEMBER', KEYS[3], old) == 0 then
                    if redis.call('HDEL', KEYS[2], old) > 0 then
                        registryChanged = 1
                    end
                    redis.call('PUBLISH', KEYS[4], ARGV[3] .. old)
                end
            end
            return registryChanged
            """;

    private static final String PUBLISH_ROSTER_SCRIPT = """
            if ARGV[3] == '1' or redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('PUBLISH', KEYS[2], ARGV[2])
            end
            return 0
            """;

    // The route refresh runs every five seconds. Only the current hop can
    // advertise a voice connection, and a late disconnect can only clear its own.
    private static final String VOICE_READY_SCRIPT = """
            if ARGV[2] == '1' then
                if redis.call('GET', KEYS[1]) == ARGV[1] then
                    redis.call('SETEX', KEYS[2], 15, ARGV[1])
                end
            elseif redis.call('GET', KEYS[2]) == ARGV[1] then
                redis.call('DEL', KEYS[2])
            end
            """;

    private static final String CLEAR_CALL_TARGET_SCRIPT = """
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then
                return -1
            end
            if redis.call('GET', KEYS[2]) ~= ARGV[2] then
                return 0
            end
            redis.call('DEL', KEYS[2])
            return 1
            """;

    private static final String PRUNE_GROUPS_SCRIPT = """
            for _, groupId in ipairs(redis.call('HKEYS', KEYS[1])) do
                local membersKey = ARGV[1] .. groupId
                local hadMembers = redis.call('SCARD', membersKey) > 0
                for _, playerId in ipairs(redis.call('SMEMBERS', membersKey)) do
                    if redis.call('GET', ARGV[2] .. playerId) ~= groupId then
                        redis.call('SREM', membersKey, playerId)
                    end
                end
                if not hadMembers and redis.call('SCARD', membersKey) == 0
                        and redis.call('SISMEMBER', KEYS[2], groupId) == 0 then
                    redis.call('HDEL', KEYS[1], groupId)
                    redis.call('DEL', membersKey)
                    redis.call('PUBLISH', KEYS[3], ARGV[3] .. groupId)
                end
            end
            return 1
            """;

    private final CrabUtilities plugin;

    private volatile JedisPool jedisPool;
    private RedisSubscription lifecycleSubscriber;
    private RedisSubscription audioSubscriber;
    private final LinkedBlockingQueue<AudioPublish> audioQueue = new LinkedBlockingQueue<>();
    private final Thread audioPublisher = Thread.ofVirtual()
            .name("CrabUtilities-VoiceBus-AudioPublish").unstarted(this::publishAudioLoop);

    RedisVoiceBus(CrabUtilities plugin) {
        this.plugin = plugin;
    }

    void start(BiConsumer<UUID, byte[]> audioHandler, Consumer<String> lifecycleHandler) {
        jedisPool = RedisPools.open(plugin.getConfig(), 8);
        audioPublisher.start();
        lifecycleSubscriber = new RedisSubscription(jedisPool, plugin.getLogger(), lifecycleHandler,
                VoiceMessages.LIFECYCLE_CHANNEL, VoiceMessages.ROSTER_CHANNEL);
        audioSubscriber = RedisSubscription.binaryPattern(jedisPool, plugin.getLogger(),
                VoiceMessages.AUDIO_CHANNEL_PREFIX + "*", (channel, message) -> {
                    int prefix = VoiceMessages.AUDIO_CHANNEL_PREFIX.length();
                    if (channel.length != prefix + 36) return;
                    UUID group = UUID.fromString(new String(channel, prefix, 36, StandardCharsets.US_ASCII));
                    audioHandler.accept(group, message);
                });
        plugin.getLogger().info("Voice bus started. Redis will be retried asynchronously if unavailable.");
    }

    enum AudioKind { SPEECH, STOP, DISCONNECT }

    private static final int MAX_QUEUED_FRAMES = 64;
    static final long MAX_SPEECH_AGE_NANOS = TimeUnit.MILLISECONDS.toNanos(120);

    synchronized void publishAudio(UUID groupId, UUID speakerId, byte[] frame, AudioKind kind) {
        if (!audioPublisher.isAlive()) return;
        if (kind == AudioKind.DISCONNECT) {
            // Discard the old session's speech before its final sequence reset.
            audioQueue.removeIf(publish -> publish.speakerId.equals(speakerId));
        } else if (kind == AudioKind.STOP) {
            // A normal pause must preserve the end of the sentence. Only
            // coalesce a stop if all speech preceding it has already expired.
            audioQueue.removeIf(publish -> publish.kind == AudioKind.STOP && publish.speakerId.equals(speakerId)
                    && publish.groupId.equals(groupId) && publish.isOld());
        } else if (audioQueue.size() >= MAX_QUEUED_FRAMES) {
            // Leave sequence resets in order and make room for fresh speech.
            for (AudioPublish publish : audioQueue) {
                if (publish.kind == AudioKind.SPEECH && audioQueue.remove(publish)) break;
            }
        }
        audioQueue.add(new AudioPublish(groupId, speakerId, frame, kind, System.nanoTime()));
    }

    void publishRoster(String message, UUID playerId, String expectedRoute) {
        if (expectedRoute == null) return;
        VoiceMessages.RosterLeave leave = VoiceMessages.decodeRosterLeave(message);
        // A departed route must still be able to retract its own roster entry.
        // Receivers match the complete hop token so this cannot remove a newer hop.
        boolean leaving = leave != null && playerId.equals(leave.playerId())
                && expectedRoute.equals(leave.route());
        submitControl("roster:" + playerId, () -> {
            JedisPool pool = jedisPool;
            if (pool == null || pool.isClosed()) return;
            try (Jedis jedis = pool.getResource()) {
                jedis.eval(PUBLISH_ROSTER_SCRIPT,
                        List.of(VoiceMessages.playerHomeKey(playerId),
                                VoiceMessages.ROSTER_CHANNEL),
                        List.of(expectedRoute, message, leaving ? "1" : "0"));
            } catch (Exception e) {
                plugin.getLogger().warning("Voice roster publish failed: " + e.getMessage());
            }
        });
    }

    void upsertGroup(VoiceMessages.GroupDefinition group, Consumer<Boolean> completion) {
        boolean accepted = submitControl("group:" + group.id(), () -> {
            boolean succeeded = false;
            JedisPool pool = jedisPool;
            try {
                if (pool != null && !pool.isClosed()) {
                    try (Jedis jedis = pool.getResource()) {
                        jedis.eval(UPSERT_GROUP_SCRIPT,
                                List.of(VoiceMessages.GROUPS_REGISTRY_KEY,
                                        VoiceMessages.PERMANENT_GROUPS_KEY,
                                        VoiceMessages.LIFECYCLE_CHANNEL),
                                List.of(group.id().toString(),
                                        VoiceMessages.encodeGroupDefinition(group),
                                        group.permanent() ? "1" : "0",
                                        VoiceMessages.encodeGroupChanged(group.id())));
                        succeeded = true;
                    }
                }
            } catch (Exception e) {
                plugin.getLogger().warning(
                        "Voice group registry write failed: " + e.getMessage());
            } finally {
                completion.accept(succeeded);
            }
        });
        if (!accepted) completion.accept(false);
    }

    VoiceMessages.GroupDefinition fetchGroup(UUID groupId) {
        JedisPool pool = jedisPool;
        if (pool == null || pool.isClosed()) return null;
        try {
            try (Jedis jedis = pool.getResource()) {
                return VoiceMessages.decodeGroupDefinition(groupId,
                        jedis.hget(VoiceMessages.GROUPS_REGISTRY_KEY, groupId.toString()));
            }
        } catch (Exception e) {
            return null;
        }
    }

    Map<UUID, VoiceMessages.GroupDefinition> fetchGroups() {
        JedisPool pool = jedisPool;
        if (pool == null || pool.isClosed()) return null;
        try (Jedis jedis = pool.getResource()) {
            Map<UUID, VoiceMessages.GroupDefinition> result = new HashMap<>();
            for (Map.Entry<String, String> entry
                    : jedis.hgetAll(VoiceMessages.GROUPS_REGISTRY_KEY).entrySet()) {
                try {
                    UUID id = UUID.fromString(entry.getKey());
                    VoiceMessages.GroupDefinition group =
                            VoiceMessages.decodeGroupDefinition(id, entry.getValue());
                    if (group != null) result.put(id, group);
                } catch (IllegalArgumentException ignored) {
                    // Skip corrupt registry entries without losing the rest.
                }
            }
            return Map.copyOf(result);
        } catch (Exception e) {
            return null;
        }
    }

    void pruneGroups() {
        submitControl("prune", () -> {
            JedisPool pool = jedisPool;
            if (pool == null || pool.isClosed()) return;
            try (Jedis jedis = pool.getResource()) {
                jedis.eval(PRUNE_GROUPS_SCRIPT,
                        List.of(VoiceMessages.GROUPS_REGISTRY_KEY,
                                VoiceMessages.PERMANENT_GROUPS_KEY,
                                VoiceMessages.LIFECYCLE_CHANNEL),
                        List.of(VoiceMessages.GROUP_MEMBERS_KEY_PREFIX,
                                VoiceMessages.PLAYER_GROUP_KEY_PREFIX,
                                VoiceMessages.OP_GROUP_CHANGED + VoiceMessages.SEP));
            } catch (Exception e) {
                plugin.getLogger().fine("Voice group lease pruning failed: " + e.getMessage());
            }
        });
    }

    /** Returns the Velocity backend + hop token, or null if not set. */
    String fetchPlayerHome(UUID playerId) {
        JedisPool pool = jedisPool;
        if (pool == null || pool.isClosed()) return null;
        try (Jedis jedis = pool.getResource()) {
            return jedis.get(VoiceMessages.playerHomeKey(playerId));
        } catch (Exception e) {
            return null;
        }
    }

    void setVoiceReady(UUID playerId, String route, boolean ready) {
        if (route == null) return;
        submitControl("voice-ready:" + playerId, () -> {
            JedisPool pool = jedisPool;
            if (pool == null || pool.isClosed()) return;
            try (Jedis jedis = pool.getResource()) {
                jedis.eval(VOICE_READY_SCRIPT, List.of(VoiceMessages.playerHomeKey(playerId),
                                VoiceMessages.VOICE_READY_KEY_PREFIX + playerId),
                        List.of(route, ready ? "1" : "0"));
            } catch (Exception e) {
                plugin.getLogger().fine("Could not update voice connection: " + e.getMessage());
            }
        });
    }

    Map<UUID, String> fetchPlayerHomes(Set<UUID> playerIds) {
        if (playerIds.isEmpty()) return Map.of();
        JedisPool pool = jedisPool;
        if (pool == null || pool.isClosed()) return null;
        List<UUID> players = List.copyOf(playerIds);
        String[] keys = new String[players.size()];
        for (int i = 0; i < players.size(); i++) {
            keys[i] = VoiceMessages.playerHomeKey(players.get(i));
        }
        try (Jedis jedis = pool.getResource()) {
            List<String> routes = jedis.mget(keys);
            Map<UUID, String> result = new HashMap<>();
            for (int i = 0; i < players.size(); i++) {
                if (routes.get(i) != null) result.put(players.get(i), routes.get(i));
            }
            return result;
        } catch (Exception e) {
            return null;
        }
    }

    ReadResult<Map<UUID, VoiceMessages.CallTarget>> fetchCallTargets(Set<UUID> playerIds) {
        if (playerIds.isEmpty()) return new ReadResult<>(true, Map.of());
        JedisPool pool = jedisPool;
        if (pool == null || pool.isClosed()) return new ReadResult<>(false, Map.of());
        List<UUID> players = List.copyOf(playerIds);
        String[] keys = new String[players.size()];
        for (int index = 0; index < players.size(); index++) {
            keys[index] = VoiceMessages.callTargetKey(players.get(index));
        }
        try (Jedis jedis = pool.getResource()) {
            List<String> encodedTargets = jedis.mget(keys);
            Map<UUID, VoiceMessages.CallTarget> result = new HashMap<>();
            for (int index = 0; index < players.size(); index++) {
                VoiceMessages.CallTarget target =
                        VoiceMessages.decodeCallTarget(encodedTargets.get(index));
                if (target != null) result.put(players.get(index), target);
            }
            return new ReadResult<>(true, Map.copyOf(result));
        } catch (Exception e) {
            return new ReadResult<>(false, Map.of());
        }
    }

    void clearCallTarget(UUID playerId, VoiceMessages.CallTarget target,
                         String expectedRoute, Runnable completion) {
        if (target == null || expectedRoute == null) {
            completion.run();
            return;
        }
        boolean accepted = submitControl("call-target:" + playerId, () -> {
            JedisPool pool = jedisPool;
            try {
                if (pool != null && !pool.isClosed()) {
                    try (Jedis jedis = pool.getResource()) {
                        jedis.eval(CLEAR_CALL_TARGET_SCRIPT,
                                List.of(VoiceMessages.playerHomeKey(playerId),
                                        VoiceMessages.callTargetKey(playerId)),
                                List.of(expectedRoute, VoiceMessages.encodeCallTarget(target)));
                    }
                }
            } catch (Exception e) {
                plugin.getLogger().fine("Call target clear failed: " + e.getMessage());
            } finally {
                completion.run();
            }
        });
        if (!accepted) completion.run();
    }

    /**
     * Returns the group UUID the player was in (across any backend),
     * or null if no record / expired. Used for auto-rejoin on server hop.
     */
    ReadResult<String> fetchPlayerGroup(UUID playerId) {
        JedisPool pool = jedisPool;
        if (pool == null || pool.isClosed()) return new ReadResult<>(false, null);
        try (Jedis jedis = pool.getResource()) {
            return new ReadResult<>(true,
                    jedis.get(VoiceMessages.playerGroupKey(playerId)));
        } catch (Exception e) {
            return new ReadResult<>(false, null);
        }
    }

    void writePlayerGroup(UUID playerId, VoiceMessages.GroupDefinition group,
                          long ttlSeconds, String expectedRoute,
                          Consumer<Boolean> completion) {
        if (group == null || expectedRoute == null) return;
        boolean accepted = submitControl("membership:" + playerId, () -> {
            boolean definitionChanged = false;
            JedisPool pool = jedisPool;
            try {
                if (pool != null && !pool.isClosed()) {
                    try (Jedis jedis = pool.getResource()) {
                        Object result = jedis.eval(SET_PLAYER_GROUP_SCRIPT,
                                List.of(VoiceMessages.playerGroupKey(playerId),
                                        VoiceMessages.GROUPS_REGISTRY_KEY,
                                        VoiceMessages.PERMANENT_GROUPS_KEY,
                                        VoiceMessages.LIFECYCLE_CHANNEL,
                                        VoiceMessages.playerHomeKey(playerId),
                                        VoiceMessages.callTargetKey(playerId)),
                                List.of(group.id().toString(), playerId.toString(),
                                        VoiceMessages.GROUP_MEMBERS_KEY_PREFIX,
                                        VoiceMessages.OP_GROUP_CHANGED + VoiceMessages.SEP,
                                        Long.toString(ttlSeconds), expectedRoute,
                                        VoiceMessages.encodeGroupDefinition(group),
                                        group.permanent() ? "1" : "0",
                                        VoiceMessages.SEP));
                        definitionChanged = result instanceof Long value && value == 1L;
                    }
                }
            } catch (Exception e) {
                plugin.getLogger().fine("writePlayerGroup failed: " + e.getMessage());
            } finally {
                completion.accept(definitionChanged);
            }
        });
        if (!accepted) completion.accept(false);
    }

    void deletePlayerGroup(UUID playerId, UUID previousGroupId, String expectedRoute,
                           Consumer<Boolean> completion) {
        if (expectedRoute == null) return;
        boolean accepted = submitControl("membership:" + playerId, () -> {
            boolean registryChanged = false;
            JedisPool pool = jedisPool;
            try {
                if (pool != null && !pool.isClosed()) {
                    try (Jedis jedis = pool.getResource()) {
                        Object result = jedis.eval(CLEAR_PLAYER_GROUP_SCRIPT,
                                List.of(VoiceMessages.playerGroupKey(playerId),
                                        VoiceMessages.GROUPS_REGISTRY_KEY,
                                        VoiceMessages.PERMANENT_GROUPS_KEY,
                                        VoiceMessages.LIFECYCLE_CHANNEL,
                                        VoiceMessages.playerHomeKey(playerId),
                                        VoiceMessages.callTargetKey(playerId)),
                                List.of(playerId.toString(),
                                        VoiceMessages.GROUP_MEMBERS_KEY_PREFIX,
                                        VoiceMessages.OP_GROUP_CHANGED + VoiceMessages.SEP,
                                        expectedRoute,
                                        previousGroupId == null ? "" : previousGroupId.toString()));
                        registryChanged = result instanceof Long value && value == 1L;
                    }
                }
            } catch (Exception ignored) {
                // The next ungrouped heartbeat retries the authoritative clear.
            } finally {
                completion.accept(registryChanged);
            }
        });
        if (!accepted) completion.accept(false);
    }

    private boolean submitControl(String key, Runnable task) {
        if (controlExecutor.isShutdown()) return false;
        Runnable previous = pendingControlTasks.put(key, task);
        if (previous != null) return true;
        try {
            controlExecutor.execute(() -> {
                Runnable latest = pendingControlTasks.remove(key);
                if (latest != null) latest.run();
            });
            return true;
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            pendingControlTasks.remove(key, task);
            // Plugin is stopping; no new state should be queued.
            return false;
        }
    }

    void shutdown() {
        controlExecutor.shutdown();
        try {
            if (!controlExecutor.awaitTermination(2L, java.util.concurrent.TimeUnit.SECONDS)) {
                controlExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            controlExecutor.shutdownNow();
        }
        if (lifecycleSubscriber != null) lifecycleSubscriber.close();
        if (audioSubscriber != null) audioSubscriber.close();
        audioPublisher.interrupt();
        audioQueue.clear();
        pendingControlTasks.clear();
        if (jedisPool != null && !jedisPool.isClosed()) {
            try { jedisPool.close(); } catch (NoClassDefFoundError ignored) {}
            jedisPool = null;
        }
    }

    private record AudioPublish(UUID groupId, UUID speakerId, byte[] frame, AudioKind kind, long queuedAt) {
        byte[] channel() {
            return VoiceMessages.audioChannel(groupId).getBytes(StandardCharsets.UTF_8);
        }

        boolean isOld() {
            return System.nanoTime() - queuedAt > MAX_SPEECH_AGE_NANOS;
        }

        boolean expired() {
            return kind == AudioKind.SPEECH && isOld();
        }
    }

    /** Keep one ordered writer. Pipeline only frames already waiting, without delaying the first. */
    private void publishAudioLoop() {
        while (!audioPublisher.isInterrupted()) {
            try {
                AudioPublish first = audioQueue.take();
                if (first.expired()) continue;
                JedisPool pool = jedisPool;
                if (pool == null || pool.isClosed()) return;
                try (Jedis jedis = pool.getResource()) {
                    // A pool wait can itself exceed the speech budget.
                    if (first.expired()) continue;
                    if (audioQueue.isEmpty()) {
                        jedis.publish(first.channel(), first.frame);
                        continue;
                    }
                    try (var pipeline = jedis.pipelined()) {
                        pipeline.publish(first.channel(), first.frame);
                        for (int i = 1; i < MAX_QUEUED_FRAMES; i++) {
                            AudioPublish next = audioQueue.poll();
                            if (next == null) break;
                            if (!next.expired()) pipeline.publish(next.channel(), next.frame);
                        }
                        pipeline.sync();
                    }
                }
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                if (audioPublisher.isInterrupted()) return;
                plugin.getLogger().fine("Voice audio publish failed: " + e.getMessage());
            }
        }
    }

    /**
     * Coalesces pending control work by entity while preserving single-threaded
     * ordering. A Redis outage therefore retains the latest state instead of
     * either growing without bound or silently dropping an authoritative leave.
     */
    private final Map<String, Runnable> pendingControlTasks =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ExecutorService controlExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread thread = new Thread(r, "CrabUtilities-VoiceBus-Control");
                thread.setDaemon(true);
                return thread;
            });

    record ReadResult<T>(boolean succeeded, T value) {}
}
