package crabcraft.net.crabUtilities.velocity.api;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.lang.reflect.Field;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

final class WebServerExecutorRegressionTest {

    public static void main(String[] args) throws Exception {
        openApiDocumentsPlayers();

        try (ThreadPoolExecutor executor = WebServer.createHttpExecutor()) {
            check(executor.getMaximumPoolSize() == 4,
                    "HTTP dispatch worker limit changed");
            check(executor.getQueue().remainingCapacity() == 128,
                    "HTTP dispatch queue is not bounded");

            Future<Boolean> request = executor.submit(
                    () -> Thread.currentThread().isVirtual());
            check(Boolean.TRUE.equals(request.get(1, TimeUnit.SECONDS)),
                    "HTTP requests must run on virtual threads");
        }
    }

    private static void openApiDocumentsPlayers() throws Exception {
        Field field = WebServer.class.getDeclaredField("OPENAPI_JSON");
        field.setAccessible(true);
        JsonObject document = JsonParser.parseString((String) field.get(null)).getAsJsonObject();
        check(document.getAsJsonObject("paths").has("/players"),
                "OpenAPI document omitted the player list");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
