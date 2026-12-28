package crabcraft.net.crabUtilities.redis;

import redis.clients.jedis.BinaryJedisPubSub;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPubSub;

import java.nio.charset.StandardCharsets;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.logging.Logger;

/** Reconnect on a dedicated virtual thread. Refresh snapshots only after Redis acknowledges SUBSCRIBE. */
public final class RedisSubscription implements AutoCloseable {
    private final Thread worker;
    private final Logger logger;
    private final String name;
    private final Consumer<Boolean> connection;
    private volatile boolean closed;
    private int retryMillis;

    public RedisSubscription(JedisPool pool, Logger logger, Consumer<String> messages, String... channels) {
        this(pool, logger, messages, connected -> {}, channels);
    }

    public RedisSubscription(JedisPool pool, Logger logger, Consumer<String> messages,
                             Consumer<Boolean> connection, String... channels) {
        this(pool, logger, String.join(",", channels), connection, (jedis, subscription) ->
                jedis.subscribe(new JedisPubSub() {
                    @Override public void onSubscribe(String channel, int count) {
                        if (count == channels.length) subscription.connected();
                    }

                    @Override public void onMessage(String channel, String message) {
                        if (subscription.closed) return;
                        try {
                            messages.accept(message);
                        } catch (RuntimeException e) {
                            logger.fine("Invalid message on " + channel + ": " + e.getMessage());
                        }
                    }
                }, channels));
    }

    public static RedisSubscription binaryPattern(JedisPool pool, Logger logger, String pattern,
                                                  BiConsumer<byte[], byte[]> messages) {
        byte[] key = pattern.getBytes(StandardCharsets.UTF_8);
        return new RedisSubscription(pool, logger, pattern, connected -> {}, (jedis, subscription) ->
                jedis.psubscribe(new BinaryJedisPubSub() {
                    @Override public void onPSubscribe(byte[] pattern, int count) {
                        subscription.connected();
                    }

                    @Override public void onPMessage(byte[] pattern, byte[] channel, byte[] message) {
                        if (subscription.closed) return;
                        try {
                            messages.accept(channel, message);
                        } catch (RuntimeException e) {
                            logger.fine("Invalid binary Redis message: " + e.getMessage());
                        }
                    }
                }, key));
    }

    private RedisSubscription(JedisPool pool, Logger logger, String name, Consumer<Boolean> connection,
                              BiConsumer<Jedis, RedisSubscription> subscribe) {
        this.logger = logger;
        this.name = name;
        this.connection = connection;
        worker = Thread.ofVirtual().name("CrabUtilities-" + name).start(() -> listen(pool, subscribe));
    }

    private void connected() {
        if (closed) return;
        connection.accept(true);
        if (retryMillis > 0) logger.info("Redis subscription restored for " + name);
        retryMillis = 0;
    }

    private void listen(JedisPool pool, BiConsumer<Jedis, RedisSubscription> subscribe) {
        while (!closed && !pool.isClosed()) {
            try (Jedis jedis = pool.getResource()) {
                if (!closed) subscribe.accept(jedis, this);
            } catch (NoClassDefFoundError ignored) {
                return; // Paper is unloading the plugin.
            } catch (RuntimeException e) {
                if (closed || pool.isClosed()) return;
                if (retryMillis == 0) {
                    logger.warning("Redis subscription unavailable for " + name + ", retrying: " + e.getMessage());
                    connection.accept(false);
                }
                retryMillis = Math.clamp(retryMillis * 2, 1000, 30_000);
                try {
                    Thread.sleep(retryMillis);
                } catch (InterruptedException interrupted) {
                    return;
                }
            }
        }
    }

    @Override public void close() {
        closed = true;
        // Interrupting a virtual thread closes its blocking socket, even mid-subscribe.
        worker.interrupt();
    }
}
