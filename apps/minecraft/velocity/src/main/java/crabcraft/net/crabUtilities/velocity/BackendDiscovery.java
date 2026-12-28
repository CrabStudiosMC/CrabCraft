package crabcraft.net.crabUtilities.velocity;

import com.velocitypowered.api.proxy.server.PingOptions;
import com.velocitypowered.api.scheduler.ScheduledTask;
import crabcraft.net.crabUtilities.identity.BackendProbe;
import redis.clients.jedis.JedisPool;

import java.time.Duration;

/** Ping the actual registered destination, including backends behind NAT or DNS aliases. */
final class BackendDiscovery implements AutoCloseable {
    private final CrabUtilitiesVelocity plugin;
    private final JedisPool pool;
    private final ScheduledTask task;
    private boolean failed;

    BackendDiscovery(CrabUtilitiesVelocity plugin, VelocityConfig config) {
        this.plugin = plugin;
        pool = RedisPools.create(config, 1);
        task = plugin.getServer().getScheduler().buildTask(plugin, this::probe)
                .repeat(Duration.ofSeconds(BackendProbe.INTERVAL_SECONDS)).schedule();
    }

    private void probe() {
        try (var redis = pool.getResource()) {
            for (var server : plugin.getServer().getAllServers()) {
                if (pool.isClosed()) return;
                String host = BackendProbe.hostname();
                redis.setex(BackendProbe.ticket(host), BackendProbe.TTL_SECONDS, server.getServerInfo().getName());
                // Offline servers simply leave their tickets to expire.
                server.ping(PingOptions.builder().virtualHost(host).timeout(Duration.ofSeconds(3)).build());
            }
            failed = false;
        } catch (RuntimeException e) {
            if (!failed && !pool.isClosed()) plugin.getLogger().warn("Backend discovery failed, will retry", e);
            failed = true;
        }
    }

    @Override
    public void close() {
        task.cancel();
        pool.close();
    }
}
