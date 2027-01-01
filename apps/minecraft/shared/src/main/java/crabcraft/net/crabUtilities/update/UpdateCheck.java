package crabcraft.net.crabUtilities.update;

import net.kyori.adventure.text.format.NamedTextColor;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static net.kyori.adventure.text.format.NamedTextColor.*;

public abstract class UpdateCheck {
    public enum State { IDLE, CHECKING, DOWNLOADING, READY, UP_TO_DATE, ERROR }

    private final AtomicReference<State> state = new AtomicReference<>(State.IDLE);
    private final String name;
    private final String current;
    private final Consumer<String> log;
    private final Consumer<String> warn;
    private volatile Instant lastCheck;
    private volatile ReleaseInfo lastSeen;
    private volatile String lastError;

    protected UpdateCheck(String name, String current, Consumer<String> log, Consumer<String> warn) {
        this.name = name;
        this.current = current;
        this.log = log;
        this.warn = warn;
    }

    public State getState() { return state.get(); }
    public ReleaseInfo getLastSeen() { return lastSeen; }
    public String getLastError() { return lastError; }

    public String lastCheckAgo() {
        if (lastCheck == null) return "never";
        long s = Duration.between(lastCheck, Instant.now()).getSeconds();
        if (s < 60) return s + "s ago";
        if (s < 3600) return (s / 60) + "m ago";
        if (s < 86400) return (s / 3600) + "h ago";
        return (s / 86400) + "d ago";
    }

    protected abstract String stage(ReleaseClient client, ReleaseInfo release) throws Exception;

    /** Run off the main thread. Only the platform knows where and how it can safely stage a JAR. */
    protected final void check(String repo, String token, boolean includePre, boolean download,
                               BiConsumer<String, NamedTextColor> report) {
        State previous = state.getAndUpdate(s -> s == State.DOWNLOADING ? s : State.CHECKING);
        if (previous == State.DOWNLOADING || previous == State.CHECKING) {
            report.accept("Update " + previous.name().toLowerCase() + " already in progress.", YELLOW);
            return;
        }

        String agent = name + "/" + current + " (+https://github.com/" + repo + ")";
        try (var client = new ReleaseClient(token, agent)) {
            ReleaseInfo release = client.latest(repo, name + ".jar");
            lastSeen = release;
            lastCheck = Instant.now();
            String tag = release.tag();
            SemVer version = SemVer.parse(current);
            if (version == null) {
                state.set(State.UP_TO_DATE);
                log.accept("Auto-update: running a SNAPSHOT/non-semver build (" + current + "); skipping update check against " + tag);
                report.accept("Running a development build (" + current + "); updates only applied to tagged builds.", GRAY);
            } else if (release.version() == null) {
                lastError = "Could not parse release tag: " + tag;
                state.set(State.ERROR);
                report.accept("Latest release tag '" + tag + "' is not a semver.", RED);
            } else if (release.prerelease() && !includePre) {
                state.set(State.UP_TO_DATE);
                report.accept("Latest release " + tag + " is a pre-release; skipping.", GRAY);
            } else if (release.version().compareTo(version) <= 0) {
                state.set(State.UP_TO_DATE);
                report.accept("Already up to date (" + current + ").", GREEN);
                log.accept("Auto-update: already up to date (" + current + ").");
            } else {
                report.accept("Update available: " + tag + " (current: " + current + ").", YELLOW);
                log.accept("Auto-update: " + tag + " available (current: " + current + ")");
                if (!download) {
                    state.set(State.IDLE);
                    return;
                }
                state.set(State.DOWNLOADING);
                String message = stage(client, release);
                state.set(State.READY);
                log.accept("Auto-update: " + message);
                report.accept(message, GREEN);
            }
        } catch (UpdateExceptions.NoReleaseException e) {
            lastError = null;
            state.set(State.UP_TO_DATE);
            log.accept("Auto-update: no releases published yet for this repo.");
            report.accept("No releases published yet.", GRAY);
        } catch (Exception e) {
            boolean limited = e instanceof UpdateExceptions.RateLimitedException;
            lastError = limited ? e.getMessage() : e.getClass().getSimpleName() + ": " + e.getMessage();
            state.set(State.ERROR);
            warn.accept((limited ? "Auto-update: " : "Auto-update failed: ") + lastError);
            report.accept(limited ? lastError : "Update failed: " + lastError, RED);
        }
    }
}
