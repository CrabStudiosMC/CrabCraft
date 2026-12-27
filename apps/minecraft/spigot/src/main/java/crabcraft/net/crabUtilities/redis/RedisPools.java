package crabcraft.net.crabUtilities.redis;

import org.bukkit.configuration.ConfigurationSection;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;

import java.time.Duration;

/** Each module owns its pool so it can reload independently without stalling other workers. */
public final class RedisPools {
    private RedisPools() {}

    public static JedisPool open(ConfigurationSection config, int connections) {
        var pool = new JedisPoolConfig();
        pool.setMaxTotal(connections);
        pool.setMaxWait(Duration.ofMillis(1500));
        String host = config.getString("redis.host", "localhost");
        int port = config.getInt("redis.port", 6379);
        String password = config.getString("redis.password", "");
        return password == null || password.isEmpty()
                ? new JedisPool(pool, host, port, 2000)
                : new JedisPool(pool, host, port, 2000, password);
    }
}
