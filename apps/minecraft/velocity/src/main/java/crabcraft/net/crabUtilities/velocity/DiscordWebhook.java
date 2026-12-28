package crabcraft.net.crabUtilities.velocity;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.slf4j.Logger;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class DiscordWebhook {

    private static final Pattern VARIABLE = Pattern.compile("\\{([a-z_]+)}");
    private final HttpClient httpClient;
    private final String webhookUrl;
    private final Logger logger;
    private CompletableFuture<Void> lastEmbed = CompletableFuture.completedFuture(null);

    public DiscordWebhook(String webhookUrl, Logger logger) {
        this.webhookUrl = webhookUrl;
        this.logger = logger;
        this.httpClient = HttpClient.newHttpClient();
    }

    /** Substitute once so text in a nickname or reason cannot introduce another variable. */
    public static String format(String template, Map<String, String> values) {
        return VARIABLE.matcher(template).replaceAll(match ->
                Matcher.quoteReplacement(values.getOrDefault(match.group(1), match.group())));
    }

    public void send(String message) {
        send(message, null, null);
    }

    public void send(String message, String username, String avatarUrl) {
        if (webhookUrl == null || webhookUrl.isEmpty()) return;

        JsonObject payload = new JsonObject();
        payload.addProperty("content", message);
        if (username != null && !username.isEmpty()) {
            payload.addProperty("username", username);
        }
        if (avatarUrl != null && !avatarUrl.isEmpty()) {
            payload.addProperty("avatar_url", avatarUrl);
        }
        post(payload);
    }

    public synchronized void sendEmbed(JsonObject embed) {
        if (webhookUrl == null || webhookUrl.isEmpty()) return;

        JsonArray embeds = new JsonArray();
        embeds.add(embed);
        JsonObject payload = new JsonObject();
        payload.add("embeds", embeds);
        // Edits and reversals must follow the initial notice, even in a burst.
        lastEmbed = lastEmbed.thenCompose(ignored -> post(payload));
    }

    private CompletableFuture<Void> post(JsonObject payload) {
        JsonObject allowedMentions = new JsonObject();
        allowedMentions.add("parse", new JsonArray());
        payload.add("allowed_mentions", allowedMentions);

        // Never log the URI or exception message, which may contain the webhook token.
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(webhookUrl))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload.toString()))
                    .build();
            return httpClient.sendAsync(request, HttpResponse.BodyHandlers.discarding())
                    .handle((response, error) -> {
                        if (error != null) {
                            logger.warn("Discord webhook failed ({})", error.getClass().getSimpleName());
                        } else if (response.statusCode() / 100 != 2) {
                            logger.warn("Discord webhook returned HTTP {}", response.statusCode());
                        }
                        return null;
                    });
        } catch (IllegalArgumentException e) {
            logger.warn("Invalid Discord webhook URL");
            return CompletableFuture.completedFuture(null);
        }
    }
}
