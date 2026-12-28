package crabcraft.net.crabUtilities;

import com.github.retrooper.packetevents.PacketEvents;

/** Called only inside optional integrations after Paper has enabled PacketEvents. */
public final class PacketEventsCompatibility {

    private PacketEventsCompatibility() {
    }

    public static void requireServerProtocol(int serverProtocol) {
        var api = PacketEvents.getAPI();
        if (api == null || !api.isInitialized()) {
            throw new UnavailableException("PacketEvents has not initialized. Check its startup log.");
        }
        // PacketEvents can identify an unknown patch release as its parent, e.g. 26.4.1 as 26.4.
        int detected = api.getServerManager().getVersion().getProtocolVersion();
        if (detected != serverProtocol) {
            throw new UnavailableException("PacketEvents detected protocol " + detected
                    + " but Paper uses " + serverProtocol
                    + ". Install a PacketEvents build that supports protocol " + serverProtocol + ".");
        }
    }

    public static final class UnavailableException extends IllegalStateException {
        private UnavailableException(String message) {
            super(message);
        }
    }
}
