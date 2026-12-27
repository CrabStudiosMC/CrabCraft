package crabcraft.net.crabUtilities.velocity;

import com.google.inject.Guice;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.PluginManager;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.messages.ChannelRegistrar;
import com.zaxxer.hikari.HikariDataSource;
import crabcraft.net.crabUtilities.velocity.db.AltQueryService;
import crabcraft.net.crabUtilities.velocity.litebans.LiteBansInfractionService;
import org.slf4j.Logger;
import org.slf4j.helpers.NOPLogger;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;

/** Simulates Velocity's reflective plugin construction without either optional API. */
final class OptionalPluginsRegressionTest {

    public static void main(String[] args) throws Exception {
        requireAbsent("net.luckperms.api.LuckPerms");
        requireAbsent("litebans.api.Events$Listener");
        verifyLifecycle(false);
        // A plugin can have a descriptor but fail to load its API.
        verifyLifecycle(true);
        verifyUnavailablePunishments();
        verifyFailedAltQuery();
    }

    private static void verifyLifecycle(boolean reportedInstalled) {
        PluginManager manager = stub(PluginManager.class, (proxy, method, args) -> {
            if (method.getName().equals("isLoaded")) return reportedInstalled;
            throw new AssertionError(method);
        });
        ChannelRegistrar channels = stub(ChannelRegistrar.class, (proxy, method, args) -> null);
        ProxyServer server = stub(ProxyServer.class, (proxy, method, args) -> switch (method.getName()) {
            case "getPluginManager" -> manager;
            case "getChannelRegistrar" -> channels;
            default -> throw new AssertionError(method);
        });
        var plugin = Guice.createInjector(binder -> {
            binder.bind(ProxyServer.class).toInstance(server);
            binder.bind(Logger.class).toInstance(NOPLogger.NOP_LOGGER);
            binder.bind(Path.class).annotatedWith(DataDirectory.class).toInstance(Path.of("."));
        }).getInstance(CrabUtilitiesVelocity.class);

        // Velocity inspects all listener methods, including generated lambdas.
        ConnectionListener.class.getDeclaredMethods();
        ConnectionListener listener = new ConnectionListener(plugin);
        // An unavailable LiteBans integration must never reach Redis setup.
        plugin.startPunishmentPublisher(null);
        listener.shutdown();
        plugin.onProxyShutdown(new ProxyShutdownEvent());
    }

    private static void verifyUnavailablePunishments() throws SQLException {
        var service = new LiteBansInfractionService(NOPLogger.NOP_LOGGER);
        try {
            service.getAllActivePunishedUuids();
            throw new AssertionError("Missing LiteBans returned a successful punishment lookup");
        } catch (LiteBansInfractionService.LiteBansUnavailableException expected) {
            // The HTTP handlers translate this exception to 503.
        }
    }

    private static void verifyFailedAltQuery() {
        try (var offline = new HikariDataSource() {
            @Override
            public Connection getConnection() throws SQLException {
                throw new SQLException("offline");
            }
        }) {
            var service = new AltQueryService(offline, NOPLogger.NOP_LOGGER);
            try {
                service.isAlt(UUID.randomUUID().toString());
                throw new AssertionError("An unknown alt status could change LuckPerms membership");
            } catch (IllegalStateException expected) {
                if (!(expected.getCause() instanceof SQLException)) throw expected;
            }
        }
    }

    private static void requireAbsent(String name) {
        try {
            Class.forName(name, false, OptionalPluginsRegressionTest.class.getClassLoader());
            throw new AssertionError("Unexpected optional API on the test classpath: " + name);
        } catch (ClassNotFoundException expected) {
            // Required by this fixture.
        }
    }

    private static <T> T stub(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> type.getSimpleName() + " test stub";
                    default -> handler.invoke(proxy, method, args);
                }));
    }
}
