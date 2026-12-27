package crabcraft.net.crabUtilities.velocity;

import com.google.gson.Gson;
import crabcraft.net.crabUtilities.metrics.BackendSnapshot;

import java.util.List;

public final class MetricsFeedRegressionTest {
    public static void main(String[] args) {
        var feed = new MetricsFeed();
        var servers = List.of("SMP", "creative");
        var world = new BackendSnapshot.World("a\"b\\c\nd", 3, 15, 17, 8, 6);
        var data = new BackendSnapshot(100, 3, 1, 42, 20, 5, 8, 12, 3, 2, 1,
                List.of(world), BackendSnapshot.Jvm.sample());
        String json = new Gson().toJson(data);
        String proxy = "crabcraft_players_online{server=\"proxy\",role=\"proxy\"} 3\n";
        feed.update(proxy, servers, List.of(json, "invalid"), 100);
        String text = feed.render(100);
        require(text.startsWith(proxy));
        require(text.contains("crabcraft_players_active{server=\"SMP\",role=\"backend\"} 2\n"));
        require(text.contains("crabcraft_backend_up{server=\"creative\",role=\"backend\"} 0\n"));
        require(text.contains("world=\"a\\\"b\\\\c\\nd\"} 15\n"));
        require(BackendSnapshot.key("SMP").equals(BackendSnapshot.key("smp")));

        // A Redis outage cannot extend the lifetime of cached data.
        feed.update(proxy, servers, null, 115);
        require(feed.render(119).contains("crabcraft_tps"));
        String stale = feed.render(120);
        require(!stale.contains("crabcraft_tps"));
        require(stale.contains("crabcraft_backend_up{server=\"SMP\",role=\"backend\"} 0\n"));
        require(stale.contains("crabcraft_backend_last_seen_timestamp_seconds{server=\"SMP\",role=\"backend\"} 100\n"));
        require(feed.render(135) == null);

        feed.update(proxy, List.of("events"), List.of(json), 140);
        require(!feed.render(140).contains("SMP"));
        require(!feed.render(140).contains("crabcraft_tps"));
    }

    private static void require(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
