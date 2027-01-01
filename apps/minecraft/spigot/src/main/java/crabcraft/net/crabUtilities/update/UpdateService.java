package crabcraft.net.crabUtilities.update;

import crabcraft.net.crabUtilities.CrabMessages;
import crabcraft.net.crabUtilities.CrabUtilities;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.Consumer;

public final class UpdateService extends UpdateCheck {
    private final CrabUtilities plugin;
    private BukkitTask periodic;

    public UpdateService(CrabUtilities plugin) {
        super("CrabUtilities", plugin.getDescription().getVersion(), plugin.getLogger()::info, plugin.getLogger()::warning);
        this.plugin = plugin;
    }

    public void start() {
        long hours = Math.max(1L, plugin.getConfig().getLong("auto-update.check-interval-hours", 6L));
        long ticks = hours * 60L * 60L * 20L;
        // initial check after 2 minutes; then every `ticks` thereafter.
        periodic = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin,
                () -> runCheck(true, null), 20L * 120L, ticks);
        plugin.getLogger().info("Auto-update enabled; checking every " + hours + "h");
    }

    public void shutdown() {
        if (periodic != null) {
            periodic.cancel();
            periodic = null;
        }
    }

    // Paper 26.4 reads misc.update-folder from paper-global.yml during early
    // startup. A blank value disables staging. Never replace the live JAR.
    static Path updateDirectory(Path plugins, String folder) throws IOException {
        if (folder.isBlank()) throw new IOException("Paper's plugin update folder is disabled");
        Path directory = plugins.resolve(folder).normalize();
        if (directory.equals(plugins.normalize())
                || Files.exists(directory) && Files.isSameFile(directory, plugins)) {
            throw new IOException("Paper's update folder must differ from the live plugins folder");
        }
        return directory;
    }

    public void runCheck(boolean download, Consumer<String> reporter) {
        var config = plugin.getConfig();
        check(config.getString("auto-update.github-repo", "CrabCraftMC/CrabCraft"),
                config.getString("auto-update.github-token", ""),
                config.getBoolean("auto-update.include-prereleases", false), download,
                reporter == null ? (message, color) -> {} : (message, color) -> reporter.accept(message));
    }

    @Override
    protected String stage(ReleaseClient client, ReleaseInfo release) throws Exception {
        Path directory = updateDirectory(plugin.getServer().getPluginsFolder().toPath(), plugin.getServer().getUpdateFolder());
        Path out = download(client, release, directory, plugin.getPluginJarFile().getName());
        if (plugin.getConfig().getBoolean("auto-update.notify-ops", true)) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                var message = CrabMessages.success("Update ").append(CrabMessages.highlight(release.tag()))
                        .append(CrabMessages.success(" staged. Restart the server to apply."));
                for (Player player : Bukkit.getOnlinePlayers()) {
                    if (player.isOp()) player.sendMessage(message);
                }
            });
        }
        return "Staged " + release.tag() + " at " + out + "; restart the server to apply.";
    }

    static Path download(ReleaseClient client, ReleaseInfo release, Path directory, String filename) throws Exception {
        Files.createDirectories(directory);
        Path target = directory.resolve(filename);
        return client.download(release, directory, (part, checksum) -> {
            try {
                return Files.move(part, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                return Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
            }
        });
    }
}
