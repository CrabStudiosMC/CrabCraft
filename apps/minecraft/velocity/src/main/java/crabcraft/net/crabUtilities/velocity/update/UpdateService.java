package crabcraft.net.crabUtilities.velocity.update;

import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import crabcraft.net.crabUtilities.update.ReleaseClient;
import crabcraft.net.crabUtilities.update.ReleaseInfo;
import crabcraft.net.crabUtilities.update.SemVer;
import crabcraft.net.crabUtilities.update.UpdateCheck;
import crabcraft.net.crabUtilities.velocity.BuildInfo;
import crabcraft.net.crabUtilities.velocity.CrabUtilitiesVelocity;
import net.kyori.adventure.text.Component;
import org.slf4j.Logger;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.CodeSource;
import java.time.Duration;
import java.util.function.Consumer;

public final class UpdateService extends UpdateCheck {
    private final CrabUtilitiesVelocity plugin;
    private final ProxyServer server;
    private final Logger logger;
    private ScheduledTask periodic;

    public UpdateService(CrabUtilitiesVelocity plugin) {
        super("CrabUtilities-Velocity", BuildInfo.VERSION, plugin.getLogger()::info, plugin.getLogger()::warn);
        this.plugin = plugin;
        this.server = plugin.getServer();
        this.logger = plugin.getLogger();
    }

    public void start() {
        long hours = Math.max(1L, plugin.getConfig().getUpdateCheckIntervalHours());
        periodic = server.getScheduler()
                .buildTask(plugin, () -> runCheck(true, null))
                .delay(Duration.ofMinutes(2))
                .repeat(Duration.ofHours(hours))
                .schedule();
        logger.info("Auto-update enabled; checking every {}h", hours);
    }

    public void shutdown() {
        if (periodic != null) {
            periodic.cancel();
            periodic = null;
        }
    }

    public void runCheck(boolean download, Consumer<Component> reporter) {
        var config = plugin.getConfig();
        check(config.getUpdateGithubRepo(), config.getUpdateGithubToken(), config.isUpdateIncludePrereleases(),
                download, reporter == null ? (message, color) -> {} : (message, color) -> reporter.accept(Component.text(message, color)));
    }

    @Override
    protected String stage(ReleaseClient client, ReleaseInfo release) throws Exception {
        Path out = StagedUpdate.download(client, release, liveJar());
        return "Staged " + release.tag() + " at " + out
                + ". It will be installed on graceful proxy shutdown and loaded on next start.";
    }

    public void installOnShutdown() {
        try {
            SemVer installed = StagedUpdate.install(liveJar(), BuildInfo.VERSION);
            if (installed != null) {
                logger.info("Auto-update: installed {} for the next proxy start.", installed);
            }
        } catch (Exception e) {
            logger.warn("Auto-update: could not install staged update. Continuing shutdown.", e);
        }
    }

    private Path liveJar() throws IOException, URISyntaxException {
        CodeSource source = plugin.getClass().getProtectionDomain().getCodeSource();
        if (source == null || source.getLocation() == null) {
            throw new IllegalStateException("Cannot identify running plugin JAR");
        }
        Path jar = Path.of(source.getLocation().toURI());
        if (!jar.getFileName().toString().endsWith(".jar")
                || !Files.isRegularFile(jar, LinkOption.NOFOLLOW_LINKS)
                || !Files.isSameFile(jar.getParent(), plugin.getDataDirectory().toAbsolutePath().getParent())) {
            throw new IllegalStateException("Expected a regular JAR in the plugins directory: " + jar);
        }
        return jar;
    }
}
