package crabcraft.net.crabUtilities.identity;

import java.util.UUID;
import java.util.regex.Pattern;

/** A status handshake carries only an opaque, short-lived Redis ticket. */
public final class BackendProbe {
    public static final int INTERVAL_SECONDS = 10;
    public static final int TTL_SECONDS = 8;
    private static final String SUFFIX = ".crabcraft.invalid";
    private static final Pattern HOST = Pattern.compile(
            "[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}" + Pattern.quote(SUFFIX));

    private BackendProbe() {}

    public static String hostname() {
        return UUID.randomUUID() + SUFFIX;
    }

    public static String ticket(String host) {
        if (host == null || !HOST.matcher(host).matches()) return null;
        return "crabcraft:identity:v1:" + host.substring(0, 36);
    }
}
