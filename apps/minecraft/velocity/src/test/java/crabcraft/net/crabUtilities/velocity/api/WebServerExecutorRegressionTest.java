package crabcraft.net.crabUtilities.velocity.api;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import crabcraft.net.crabUtilities.velocity.api.WebServer.LeaderboardQuery;
import crabcraft.net.crabUtilities.velocity.api.WebServer.PlayerRoute;

import java.lang.reflect.Field;
import java.net.URI;
import java.util.Locale;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

final class WebServerExecutorRegressionTest {

    public static void main(String[] args) throws Exception {
        openApiDocumentsPlayers();
        playerRoutes();
        leaderboardPagination();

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

    private static void playerRoutes() {
        String uuid = "AB123456-0000-4000-8000-ABCDEF012345";
        String compact = uuid.replace("-", "");
        check(PlayerRoute.parse("stats").equals(new PlayerRoute.Online("stats")), "username treated as a resource");
        for (var resource : PlayerRoute.Resource.values()) {
            String suffix = "/" + resource.name().toLowerCase(Locale.ROOT);
            boolean infractions = resource == PlayerRoute.Resource.INFRACTIONS;
            var expected = new PlayerRoute.History(infractions ? uuid.toLowerCase(Locale.ROOT) : uuid, resource);
            check(PlayerRoute.parse(uuid + suffix).equals(expected), "incorrect player lookup " + suffix);
            check(PlayerRoute.parse(compact + suffix).equals(infractions
                    ? expected : new PlayerRoute.Invalid("invalid uuid format")), "wrong compact UUID policy " + suffix);
            check(PlayerRoute.parse("a/b" + suffix).equals(new PlayerRoute.Invalid("invalid uuid format")),
                    "unexpected extra path segment " + suffix);
        }
        check(PlayerRoute.parse(uuid + "/Stats").equals(new PlayerRoute.Invalid("invalid username")),
                "unexpected case-insensitive resource");
    }

    private static void leaderboardPagination() {
        var defaults = new LeaderboardQuery(null, 100, 0, null, false);
        check(LeaderboardQuery.parse(URI.create("/")).equals(defaults), "wrong default pagination");
        check(LeaderboardQuery.parse(URI.create("/?offset=x&limit=9999999999&show_hidden=TRUE")).equals(defaults),
                "malformed page parameters changed the defaults");
        var query = URI.create("/?season=season+8&limit=7&limit=14&offset=3&category=a%26b&show_hidden=true");
        check(LeaderboardQuery.parse(query).equals(new LeaderboardQuery("season 8", 14, 3, "a&b", true)),
                "query decoding, repeated parameter precedence or hidden-player flag changed");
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
