package crabcraft.net.crabUtilities.voicechat;

import crabcraft.net.crabUtilities.media.VoiceMediaRegistry;
import crabcraft.net.crabUtilities.media.audio.AudioEngine;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.audiochannel.AudioPlayer;
import de.maxhenkel.voicechat.api.audiochannel.StaticAudioChannel;
import de.maxhenkel.voicechat.api.opus.OpusEncoder;
import de.maxhenkel.voicechat.api.opus.OpusEncoderMode;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/** One live decoder per backend with listeners. Allow brief reconnects without restarting it. */
final class LofiStreamPlayer implements AutoCloseable {
    static final long RETRY_SECONDS = TimeUnit.MINUTES.toSeconds(5L);
    private static final int IDLE_SECONDS = 60;
    private static final UUID CHANNEL_ID = UUID.nameUUIDFromBytes(
            "crabcraft:svc:lofi:stream".getBytes(StandardCharsets.UTF_8));

    private final VoicechatServerApi api;
    private final UUID groupId;
    private final String sourceUrl;
    private final float musicVolume;
    private final Logger logger;
    private final Map<UUID, VoicechatConnection> targets = new HashMap<>();
    private volatile boolean running;
    private StaticAudioChannel channel;
    private Thread worker;

    LofiStreamPlayer(VoicechatServerApi api, UUID groupId, String sourceUrl,
                     float musicVolume, Logger logger) {
        this.api = api;
        this.groupId = groupId;
        this.sourceUrl = sourceUrl;
        this.musicVolume = Math.max(0F, Math.min(1F, musicVolume));
        this.logger = logger;
    }

    synchronized void start() {
        if (running) return;
        if (!openChannel()) {
            logger.warning("Could not create the 24/7 Lofi audio channel");
            return;
        }
        running = true;
        worker = Thread.ofVirtual().name("CrabUtilities-Lofi").start(this::playLoop);
    }

    boolean openChannel() {
        StaticAudioChannel opened = api.createStaticAudioChannel(CHANNEL_ID);
        if (opened == null) return false;
        opened.setBypassGroupIsolation(true);
        opened.setCategory(VoiceMediaRegistry.LOFI_CATEGORY);
        opened.setFilter(serverPlayer -> {
            VoicechatConnection connection = api.getConnectionOf(serverPlayer.getUuid());
            return connection != null && connection.getGroup() != null
                    && groupId.equals(connection.getGroup().getId());
        });
        channel = opened;
        return true;
    }

    void reconcileTarget(VoicechatConnection connection) {
        if (connection == null) return;
        UUID currentGroupId = connection.getGroup() == null ? null : connection.getGroup().getId();
        updateTarget(connection, currentGroupId);
    }

    synchronized void updateTarget(VoicechatConnection connection, UUID currentGroupId) {
        if (connection == null) return;
        UUID playerId = connection.getPlayer().getUuid();
        StaticAudioChannel currentChannel = channel;
        if (currentChannel == null) return;

        if (!groupId.equals(currentGroupId)) {
            removeTarget(playerId);
            return;
        }

        VoicechatConnection previous = targets.put(playerId, connection);
        if (previous == connection) return;
        if (previous != null) {
            currentChannel.removeTarget(previous);
        }
        currentChannel.addTarget(connection);
        notifyAll();
    }

    synchronized void removeTarget(UUID playerId) {
        VoicechatConnection connection = targets.remove(playerId);
        StaticAudioChannel currentChannel = channel;
        if (connection != null && currentChannel != null) {
            currentChannel.removeTarget(connection);
        }
    }

    private synchronized StaticAudioChannel awaitListeners() throws InterruptedException {
        while (running && targets.isEmpty()) wait();
        return channel;
    }

    private synchronized boolean hasListeners() {
        return !targets.isEmpty();
    }

    private void playLoop() {
        boolean refresh = false;
        boolean warned = false;
        try {
            while (running && !Thread.currentThread().isInterrupted()) {
                StaticAudioChannel destination = awaitListeners();
                if (!running) return;
                try (var stream = AudioEngine.getInstance().openLofiStream(sourceUrl, musicVolume, refresh)) {
                    if (!running) return;
                    if (stream != null && hasListeners()) {
                        warned = false;
                        long start = System.nanoTime();
                        boolean ended = play(destination, stream);
                        refresh = ended && !canReplay(stream.pcm().endedCleanly(), System.nanoTime() - start);
                        if (!refresh) continue;
                    } else if (stream == null && !warned) {
                        logger.warning("Could not resolve CrabFM. Retrying in five minutes.");
                        warned = true;
                    } else if (stream != null) {
                        continue;
                    }
                } catch (InterruptedException e) {
                    throw e;
                } catch (Exception e) {
                    if (!warned && running) logger.warning("CrabFM playback failed: " + e.getMessage());
                    warned = true;
                }
                if (running) TimeUnit.SECONDS.sleep(RETRY_SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // A live endpoint that returns an empty or very short clip must not create a restart loop.
    static boolean canReplay(boolean cleanEnd, long playedNanos) {
        return cleanEnd && playedNanos >= TimeUnit.SECONDS.toNanos(10);
    }

    private boolean play(StaticAudioChannel destination, AudioEngine.OpenedStream stream)
            throws InterruptedException {
        OpusEncoder encoder = api.createEncoder(OpusEncoderMode.AUDIO);
        try {
            AudioPlayer player = api.createAudioPlayer(destination, encoder, stream.pcm().frames());
            CountDownLatch stopped = new CountDownLatch(1);
            player.setOnStopped(stopped::countDown);
            try {
                if (!running) return false;
                player.startPlaying();
                int idle = 0;
                while (running && !stopped.await(1L, TimeUnit.SECONDS)) {
                    idle = hasListeners() ? 0 : idle + 1;
                    if (idle >= IDLE_SECONDS) return false;
                }
                return true;
            } finally {
                player.stopPlaying();
            }
        } finally {
            encoder.close();
        }
    }

    @Override
    public synchronized void close() {
        running = false;
        if (worker != null) worker.interrupt();
        targets.clear();
        if (channel != null) {
            try { channel.flush(); } catch (Exception ignored) {}
            try { channel.clearTargets(); } catch (Exception ignored) {}
            channel = null;
        }
    }
}
