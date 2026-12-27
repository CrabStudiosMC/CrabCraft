package crabcraft.net.crabUtilities.velocity.moderation;

import com.google.gson.Gson;
import com.velocitypowered.api.util.UuidUtils;
import crabcraft.net.crabUtilities.velocity.db.PunishmentRepository.Target;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

record MinecraftProfile(String id, String name) {
    private static final Gson GSON = new Gson();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    static CompletableFuture<Target> lookup(String username) {
        var request = HttpRequest.newBuilder(URI.create("https://api.mojang.com/users/profiles/minecraft/" + username))
                .timeout(Duration.ofSeconds(5)).build();
        return HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString()).thenApply(response -> {
            if (response.statusCode() == 204 || response.statusCode() == 404) return null;
            if (response.statusCode() != 200) throw new IllegalStateException("Profile lookup failed: " + response.statusCode());
            var profile = GSON.fromJson(response.body(), MinecraftProfile.class);
            if (profile == null || !username.equalsIgnoreCase(profile.name()) || profile.id() == null
                    || !profile.id().matches("[0-9a-fA-F]{32}")) {
                throw new IllegalArgumentException("Invalid Minecraft profile.");
            }
            return new Target(UuidUtils.fromUndashed(profile.id()), profile.name(), null);
        });
    }
}
