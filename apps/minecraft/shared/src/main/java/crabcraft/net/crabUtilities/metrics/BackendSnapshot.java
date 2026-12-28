package crabcraft.net.crabUtilities.metrics;

import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Locale;

public record BackendSnapshot(long timestamp, int players, int afk, long chat, double tps,
                              double meanMs, double p95Ms, double p99Ms,
                              long over50, long over100, long over500, List<World> worlds, Jvm jvm) {
    public static final int TTL_SECONDS = 20;

    public static String key(String server) {
        return "crabcraft:metrics:v1:" + server.toLowerCase(Locale.ROOT);
    }

    public record World(String name, int players, int chunks, int entities, int view, int simulation) {}

    public record Jvm(long heapUsed, long heapMax, double uptime, double gcSeconds) {
        public static Jvm sample() {
            var heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
            long gc = 0;
            for (var bean : ManagementFactory.getGarbageCollectorMXBeans()) {
                gc += Math.max(0, bean.getCollectionTime());
            }
            return new Jvm(heap.getUsed(), heap.getMax(),
                    ManagementFactory.getRuntimeMXBean().getUptime() / 1000.0, gc / 1000.0);
        }
    }
}
