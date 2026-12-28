package crabcraft.net.crabUtilities.velocity;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import crabcraft.net.crabUtilities.metrics.BackendSnapshot;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static crabcraft.net.crabUtilities.metrics.BackendSnapshot.TTL_SECONDS;

/** The HTTP thread only reads pre-rendered samples. Recheck freshness even if polling stalls. */
final class MetricsFeed implements HttpHandler {
    private static final Gson GSON = new Gson();
    private record Backend(long seen, String samples) {}
    private record Export(long refreshed, String proxy, Map<String, Backend> backends) {}
    private volatile Export current = new Export(0, null, Map.of());

    void update(String proxy, List<String> servers, List<String> values, long now) {
        var next = new HashMap<String, Backend>();
        for (int i = 0; i < servers.size(); i++) {
            String server = servers.get(i);
            next.put(server, current.backends.getOrDefault(server, new Backend(0, "")));
            if (values == null || values.get(i) == null) continue;
            try {
                var data = GSON.fromJson(values.get(i), BackendSnapshot.class);
                if (data == null || data.timestamp() > now + 5 || now - data.timestamp() >= TTL_SECONDS) continue;
                var out = new Samples(server, "backend");
                out.backend(data);
                next.put(server, new Backend(data.timestamp(), out.toString()));
            } catch (RuntimeException ignored) {
                // A malformed publisher must not prevent other servers from being scraped.
            }
        }
        current = new Export(now, proxy, next);
    }

    String render(long now) {
        var snapshot = current;
        if (now - snapshot.refreshed >= TTL_SECONDS || snapshot.proxy == null) return null;
        var body = new StringBuilder(snapshot.proxy);
        snapshot.backends.forEach((name, backend) -> {
            var status = new Samples(name, "backend");
            boolean up = !backend.samples.isEmpty() && now - backend.seen < TTL_SECONDS;
            status.add("backend_up", up ? 1 : 0);
            status.add("backend_last_seen_timestamp_seconds", backend.seen);
            body.append(status);
            if (up) body.append(backend.samples);
        });
        return body.toString();
    }

    @Override
    public void handle(HttpExchange request) throws IOException {
        try (request) {
            if (!"/metrics".equals(request.getRequestURI().getPath())) {
                request.sendResponseHeaders(404, -1);
                return;
            }
            if (!"GET".equals(request.getRequestMethod())) {
                request.sendResponseHeaders(405, -1);
                return;
            }
            String text = render(Instant.now().getEpochSecond());
            if (text == null) {
                request.sendResponseHeaders(503, -1);
                return;
            }
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            request.getResponseHeaders().set("Content-Type", "text/plain; version=0.0.4; charset=utf-8");
            request.sendResponseHeaders(200, bytes.length);
            request.getResponseBody().write(bytes);
        }
    }

    static final class Samples {
        private final StringBuilder text = new StringBuilder();
        private final String labels;

        Samples(String server, String role) {
            labels = "server=\"" + escape(server) + "\",role=\"" + role + "\"";
        }

        private static String escape(String value) {
            return value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
        }

        void add(String name, Number value, String... extra) {
            text.append("crabcraft_").append(name).append('{').append(labels);
            if (extra.length != 0) text.append(',').append(extra[0]).append("=\"").append(escape(extra[1])).append('"');
            text.append("} ").append(value).append('\n');
        }

        void jvm(BackendSnapshot.Jvm jvm) {
            add("jvm_heap_used_bytes", jvm.heapUsed());
            add("jvm_heap_max_bytes", jvm.heapMax());
            add("jvm_uptime_seconds", jvm.uptime());
            add("jvm_gc_collection_seconds_total", jvm.gcSeconds());
        }

        private void backend(BackendSnapshot data) {
            add("players_online", data.players());
            add("players_afk", data.afk());
            add("players_active", data.players() - data.afk());
            add("chat_messages_total", data.chat());
            add("tps", data.tps());
            add("mspt", data.meanMs(), "stat", "mean");
            add("mspt", data.p95Ms(), "stat", "p95");
            add("mspt", data.p99Ms(), "stat", "p99");
            add("slow_ticks_total", data.over50(), "threshold_ms", "50");
            add("slow_ticks_total", data.over100(), "threshold_ms", "100");
            add("slow_ticks_total", data.over500(), "threshold_ms", "500");
            for (var world : data.worlds()) {
                add("world_players", world.players(), "world", world.name());
                add("world_loaded_chunks", world.chunks(), "world", world.name());
                add("world_entities", world.entities(), "world", world.name());
                add("world_view_distance", world.view(), "world", world.name());
                add("world_simulation_distance", world.simulation(), "world", world.name());
            }
            jvm(data.jvm());
        }

        @Override public String toString() { return text.toString(); }
    }
}
