package crabcraft.net.crabUtilities.redis;

import org.bukkit.configuration.file.YamlConfiguration;
import redis.clients.jedis.JedisPool;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/** CRABCRAFT_TEST_REDIS points at a binary, never an existing server. */
public final class RedisSubscriptionRegressionTest {
    private static final String CHANNEL = "test:messages";
    private static final Logger LOG = Logger.getAnonymousLogger();

    public static void main(String[] args) throws Exception {
        LOG.setLevel(Level.OFF);
        var config = new YamlConfiguration();
        config.set("redis.host", "127.0.0.1");
        try (var pool = RedisPools.open(config, 4)) {
            check(pool.getMaxTotal() == 4 && pool.getMaxWaitDuration().toMillis() == 1500, "unbounded Redis pool");
        }
        String binary = System.getenv("CRABCRAFT_TEST_REDIS");
        if (binary == null) return;
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            config.set("redis.port", socket.getLocalPort());
        }
        config.set("redis.password", UUID.randomUUID().toString());
        var dir = Files.createTempDirectory("crab-redis");
        var server = new ProcessBuilder(binary, "--bind", "127.0.0.1",
                "--port", config.getString("redis.port"), "--dir", dir.toString(),
                "--save", "", "--appendonly", "no", "--loglevel", "warning",
                "--requirepass", config.getString("redis.password")).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD);
        try (var pool = RedisPools.open(config, 3)) {
            Process redis = server.start();
            try {
                var changes = new LinkedBlockingQueue<Boolean>();
                var messages = new LinkedBlockingQueue<String>();
                var voice = new LinkedBlockingQueue<byte[]>();
                try (var subscriber = new RedisSubscription(pool, LOG, message -> {
                    if (message.equals("bad")) throw new IllegalArgumentException();
                    messages.add(message);
                }, changes::add, CHANNEL, "test:roster");
                     var binarySubscriber = RedisSubscription.binaryPattern(pool, LOG, "voice:*", (channel, frame) -> {
                         if (frame.length == 1) throw new IllegalArgumentException();
                         if (new String(channel, StandardCharsets.UTF_8).equals("voice:group")) voice.add(frame);
                     })) {
                    Boolean connected = changes.poll(5, TimeUnit.SECONDS);
                    if (Boolean.FALSE.equals(connected)) connected = changes.poll(5, TimeUnit.SECONDS);
                    check(Boolean.TRUE.equals(connected), "Redis connection not established");
                    verifyDelivery(pool, messages, voice);
                    stop(redis);
                    check(Boolean.FALSE.equals(changes.poll(5, TimeUnit.SECONDS)), "disconnect was ignored");
                    redis = server.start();
                    check(Boolean.TRUE.equals(changes.poll(8, TimeUnit.SECONDS)), "subscription not restored");
                    verifyDelivery(pool, messages, voice);
                }
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                while (pool.getNumActive() != 0 && System.nanoTime() < deadline) Thread.sleep(10);
                check(pool.getNumActive() == 0, "subscription retained a connection after close");
                try (var jedis = pool.getResource()) {
                    check(jedis.publish(CHANNEL, "late") == 0 && jedis.pubsubNumPat() == 0,
                            "disabled subscriber still connected");
                }
                RedisPlayerCacheChecks.verify(config, pool);
                System.out.println("Verified Redis delivery, restart, shutdown and player session changes.");
            } finally {
                stop(redis);
            }
        } finally {
            Files.deleteIfExists(dir);
        }
    }

    private static void verifyDelivery(JedisPool pool, LinkedBlockingQueue<String> messages,
                                       LinkedBlockingQueue<byte[]> voice) throws Exception {
        try (var jedis = pool.getResource()) {
            jedis.publish(CHANNEL, "bad");
            check(jedis.publish(CHANNEL, "ok") == 1 && "ok".equals(messages.poll(3, TimeUnit.SECONDS)),
                    "malformed message interrupted later deliveries");
            check(jedis.publish("test:roster", "join") == 1 && "join".equals(messages.poll(3, TimeUnit.SECONDS)),
                    "roster channel was not subscribed");
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
            while (jedis.pubsubNumPat() == 0 && System.nanoTime() < deadline) Thread.sleep(10);
            byte[] channel = "voice:group".getBytes(StandardCharsets.UTF_8);
            byte[] frame = {0, -1, -128, 9};
            jedis.publish(channel, new byte[]{1});
            check(jedis.publish(channel, frame) == 1 && Arrays.equals(frame, voice.poll(3, TimeUnit.SECONDS)),
                    "binary subscription interrupted or changed the payload");
        }
    }

    private static void stop(Process process) throws Exception {
        process.destroy();
        if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly().waitFor();
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
