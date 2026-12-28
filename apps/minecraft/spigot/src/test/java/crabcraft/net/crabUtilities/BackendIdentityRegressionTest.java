package crabcraft.net.crabUtilities;

import crabcraft.net.crabUtilities.identity.BackendProbe;
import crabcraft.net.crabUtilities.metrics.BackendSnapshot;

import java.util.concurrent.atomic.AtomicReference;

final class BackendIdentityRegressionTest {
    public static void main(String[] args) {
        String host = BackendProbe.hostname();
        check(!host.equals(BackendProbe.hostname()), "ticket reused");
        check(BackendProbe.ticket(host).equals("crabcraft:identity:v1:" + host.substring(0, 36)),
                "handshake and Redis keys disagree");
        check(BackendProbe.ticket(null) == null && BackendProbe.ticket("play.crabcraft.net") == null
                && BackendProbe.ticket("SMP.crabcraft.invalid") == null
                && BackendProbe.ticket(host + ".example.com") == null
                && BackendProbe.ticket(host + "\0SMP") == null, "accepted an unrelated hostname");

        var claims = new BackendIdentity.Claims();
        long lifetime = BackendIdentity.Claims.EXPIRY;
        check(claims.resolve(0).isEmpty(), "invented a name before discovery");
        claims.record("TrialSMP", 0);
        claims.record("TrialSMP", lifetime / 2);
        String detected = claims.resolve(lifetime);
        check(detected.equals("TrialSMP"), "refresh lost the exact registration name");
        check(BackendSnapshot.key(detected).equals("crabcraft:metrics:v1:trialsmp"),
                "metrics key changed");
        claims.record("Alias", lifetime);
        check(claims.resolve(lifetime).isEmpty() && claims.ambiguous(), "chose an arbitrary alias");
        check(claims.resolve(lifetime + lifetime / 2).equals("Alias"), "rename did not recover");
        check(claims.resolve(2 * lifetime).isEmpty(), "stale identity never expired");

        var shared = new AtomicReference<>("");
        var automatic = BackendIdentity.forFeature(" auto ", shared::get);
        var blank = BackendIdentity.forFeature(" ", shared::get);
        var manual = BackendIdentity.forFeature(" OldName ", shared::get);
        check(automatic.get().isEmpty() && manual.get().equals("OldName"), "override needs a probe");
        shared.set(detected);
        check(blank.get().equals(detected) && automatic.get().equals(detected), "late discovery ignored");
        shared.set("Other");
        check(automatic.get().equals("Other") && manual.get().equals("OldName"), "reload lost precedence");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
