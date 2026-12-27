package crabcraft.net.crabUtilities.velocity;

import com.velocitypowered.api.network.ProtocolVersion;

import java.util.Arrays;

final class JadeClientProtocolPayloadRegressionTest {

    public static void main(String[] args) {
        byte[] encoded = ConnectionListener.encodeClientProtocol(776);
        check(Arrays.equals(encoded, new byte[]{0, 0, 3, 8}),
                "the proxy encoded the 26.2 protocol payload incorrectly");
        check(Arrays.equals(ConnectionListener.encodeClientProtocol(777), new byte[]{0, 0, 3, 9}),
                "the proxy encoded the 26.3 protocol payload incorrectly");
        check(Arrays.equals(ConnectionListener.encodeClientProtocol(ProtocolVersion.MINECRAFT_26_4.getProtocol()),
                        new byte[]{0, 0, 3, 10}),
                "26.4 client protocol must reach the backend unchanged");
        check(Arrays.equals(ConnectionListener.encodeClientProtocol(ProtocolVersion.MINECRAFT_26_4_1.getProtocol()),
                        new byte[]{0, 0, 3, 11}),
                "26.4.1 must be distinguishable from 26.4 on the backend");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
