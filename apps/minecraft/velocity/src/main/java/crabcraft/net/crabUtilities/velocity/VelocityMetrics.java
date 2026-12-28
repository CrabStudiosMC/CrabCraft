package crabcraft.net.crabUtilities.velocity;

import com.sun.net.httpserver.HttpServer;
import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PreLoginEvent;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.event.player.PlayerChatEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.proxy.ProxyPingEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.zaxxer.hikari.HikariDataSource;
import crabcraft.net.crabUtilities.metrics.BackendSnapshot;
import crabcraft.net.crabUtilities.velocity.api.WebServer;
import redis.clients.jedis.JedisPool;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;

public final class VelocityMetrics implements AutoCloseable {
    private final LongAdder pings = new LongAdder(), attempts = new LongAdder(), failures = new LongAdder();
    private final LongAdder joins = new LongAdder(), switches = new LongAdder(), disconnects = new LongAdder();
    private final LongAdder kicks = new LongAdder(), chat = new LongAdder(), commands = new LongAdder();
    private final MetricsFeed feed = new MetricsFeed();
    private final HttpServer http;
    private final JedisPool redis;
    private final HikariDataSource db;
    private final WebServer api;
    private final ProxyServer proxy;
    private final CrabUtilitiesVelocity plugin;
    private final ScheduledExecutorService workers =
            Executors.newScheduledThreadPool(2, Thread.ofPlatform().daemon().name("crab-metrics-", 0).factory());
    private int peak;
    private long redisErrors;
    private volatile long dbErrors;
    private volatile double dbSeconds = Double.NaN;

    VelocityMetrics(CrabUtilitiesVelocity plugin, VelocityConfig config) throws IOException {
        this.plugin = plugin;
        proxy = plugin.getServer();
        db = plugin.getPgWriter().getDataSource();
        api = plugin.getWebServer();
        String bind = config.getMetricsBind().trim();
        if (bind.isEmpty()) throw new IllegalArgumentException("metrics.bind cannot be blank");
        http = HttpServer.create(new InetSocketAddress(bind, config.getMetricsPort()), 0);
        redis = RedisPools.create(config, 1);
        http.createContext("/metrics", feed);
        http.start();
        proxy.getEventManager().register(plugin, this);
        workers.scheduleWithFixedDelay(() -> refresh(config), 0, 5, TimeUnit.SECONDS);
        workers.scheduleWithFixedDelay(this::probeDatabase, 0, 30, TimeUnit.SECONDS);
    }

    @Subscribe public void ping(ProxyPingEvent event) { pings.increment(); }
    @Subscribe public void chat(PlayerChatEvent event) { chat.increment(); }

    @Subscribe(order = PostOrder.LAST)
    public void login(PreLoginEvent event) {
        attempts.increment();
        if (!event.getResult().isAllowed()) failures.increment();
    }

    @Subscribe public void connect(ServerPostConnectEvent event) {
        if (event.getPreviousServer() == null) joins.increment();
        else switches.increment();
    }

    @Subscribe public void disconnect(DisconnectEvent event) {
        if (event.getLoginStatus() == DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN) disconnects.increment();
        else failures.increment();
    }

    @Subscribe public void kick(KickedFromServerEvent event) {
        if (event.kickedDuringServerConnect()) kicks.increment();
    }

    @Subscribe public void command(CommandExecuteEvent event) {
        if (event.getCommandSource() instanceof Player) commands.increment();
    }

    private void refresh(VelocityConfig config) {
        try {
            var out = new MetricsFeed.Samples("proxy", "proxy");
            var servers = proxy.getAllServers().stream().map(s -> s.getServerInfo().getName())
                    .filter(config::includesMetricsFor).toList();
            String[] keys = servers.stream().map(BackendSnapshot::key).toArray(String[]::new);
            List<String> values = null;
            long start = System.nanoTime();
            try (var client = redis.getResource()) {
                if (keys.length == 0) client.ping();
                values = keys.length == 0 ? List.of() : client.mget(keys);
                out.add("redis_read_seconds", (System.nanoTime() - start) / 1e9);
            } catch (RuntimeException e) {
                redisErrors++;
            }
            out.add("redis_up", values == null ? 0 : 1);
            out.add("redis_read_errors_total", redisErrors);
            var pool = db.getHikariPoolMXBean();
            out.add("postgres_connections_active", pool.getActiveConnections());
            out.add("postgres_connections_max", db.getMaximumPoolSize());
            out.add("postgres_probe_seconds", dbSeconds);
            out.add("postgres_probe_errors_total", dbErrors);
            out.add("api_requests_total", api.requestCount());
            out.add("api_errors_total", api.errorCount());
            out.add("api_request_seconds_total", api.requestSeconds());
            out.add("server_list_pings_total", pings.sum());
            out.add("login_attempts_total", attempts.sum());
            out.add("login_failures_total", failures.sum());
            out.add("joins_total", joins.sum());
            out.add("disconnects_total", disconnects.sum());
            out.add("server_switches_total", switches.sum());
            out.add("backend_connect_kicks_total", kicks.sum());
            out.add("chat_attempts_total", chat.sum());
            out.add("commands_total", commands.sum());
            players(out);
            out.jvm(BackendSnapshot.Jvm.sample());
            feed.update(out.toString(), servers, values, Instant.now().getEpochSecond());
        } catch (RuntimeException e) {
            if (!workers.isShutdown()) plugin.getLogger().warn("Metrics refresh failed", e);
        }
    }

    private void players(MetricsFeed.Samples out) {
        var versions = new HashMap<String, Integer>();
        var players = List.copyOf(proxy.getAllPlayers());
        int online = players.size();
        long[] latency = new long[online];
        int count = 0;
        long sum = 0;
        for (var player : players) {
            versions.merge(player.getProtocolVersion().getName(), 1, Integer::sum);
            long ping = player.getPing();
            if (ping < 0) continue;
            latency[count++] = ping;
            sum += ping;
        }
        peak = Math.max(peak, online);
        out.add("players_online", online);
        out.add("players_peak", peak);
        versions.forEach((name, n) -> out.add("players_by_version", n, "version", name));
        if (count > 0) {
            Arrays.sort(latency, 0, count);
            out.add("ping_ms", (double) sum / count, "stat", "mean");
            out.add("ping_ms", latency[(count * 95 - 1) / 100], "stat", "p95");
        }
    }

    private void probeDatabase() {
        long start = System.nanoTime();
        try (var connection = db.getConnection(); var query = connection.createStatement()) {
            query.setQueryTimeout(2);
            query.execute("SELECT 1");
            dbSeconds = (System.nanoTime() - start) / 1e9;
        } catch (SQLException e) {
            dbSeconds = Double.NaN;
            dbErrors++;
        }
    }

    @Override public void close() {
        proxy.getEventManager().unregisterListener(plugin, this);
        http.stop(0);
        workers.shutdownNow();
        redis.close();
    }
}
