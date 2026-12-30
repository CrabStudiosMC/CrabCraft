package crabcraft.net.crabUtilities.media.audio;

import de.maxhenkel.voicechat.api.opus.OpusEncoder;
import org.concentus.OpusApplication;
import org.concentus.OpusException;
import org.concentus.OpusSignal;

import java.util.Arrays;

/** One full-band mono encoder per jukebox. Simple Voice Chat schedules one packet every 20 ms. */
final class DiscOpusEncoder implements OpusEncoder {
  private final byte[] packet;
  private org.concentus.OpusEncoder codec;

  DiscOpusEncoder(int mtu) throws OpusException {
    packet = new byte[Math.min(mtu, 1275)];
    codec = new org.concentus.OpusEncoder(48_000, 1, OpusApplication.OPUS_APPLICATION_AUDIO);
    codec.setSignalType(OpusSignal.OPUS_SIGNAL_MUSIC);
    codec.setComplexity(10);
    codec.setUseVBR(true);
    codec.setUseConstrainedVBR(true);
    // At 50 packets per second, leave room for peaks on servers with a smaller MTU.
    codec.setBitrate(Math.min(192_000, packet.length * 8 * 40));
  }

  @Override public synchronized byte[] encode(short[] frame) {
    if (codec == null) throw new IllegalStateException("Disc encoder closed");
    if (frame.length != FfmpegPcmStream.FRAME_SAMPLES) throw new IllegalArgumentException("Expected 20 ms of mono PCM");
    try {
      int size = codec.encode(frame, 0, frame.length, packet, 0, packet.length);
      return Arrays.copyOf(packet, size);
    } catch (OpusException e) {
      throw new IllegalStateException("Could not encode disc audio", e);
    }
  }

  @Override public synchronized void resetState() {
    if (codec != null) codec.resetState();
  }

  @Override public synchronized boolean isClosed() {
    return codec == null;
  }

  @Override public synchronized void close() {
    codec = null;
  }
}
