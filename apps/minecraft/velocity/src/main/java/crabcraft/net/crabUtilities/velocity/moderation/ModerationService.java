package crabcraft.net.crabUtilities.velocity.moderation;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.util.UuidUtils;
import crabcraft.net.crabUtilities.moderation.ModerationMessages;
import crabcraft.net.crabUtilities.moderation.PunishmentEdit;
import crabcraft.net.crabUtilities.velocity.CrabUtilitiesVelocity;
import crabcraft.net.crabUtilities.velocity.DiscordWebhook;
import crabcraft.net.crabUtilities.velocity.db.PunishmentRepository;
import crabcraft.net.crabUtilities.velocity.db.PunishmentRepository.Lookup;
import crabcraft.net.crabUtilities.velocity.db.PunishmentRepository.Target;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.stream.Stream;

import static crabcraft.net.crabUtilities.velocity.moderation.PunishmentMessages.error;
import static crabcraft.net.crabUtilities.velocity.moderation.PunishmentMessages.notice;

public final class ModerationService {
    private final CrabUtilitiesVelocity plugin;
    private final PunishmentRepository repository;
    private final DiscordWebhook webhook;
    private final Path maintenanceFile;
    private volatile boolean maintenance;
    private final ConcurrentSkipListMap<Integer, Punishment> recent = new ConcurrentSkipListMap<>();
    private final Map<UUID, List<Punishment>> bans = new ConcurrentHashMap<>();
    private final Map<UUID, List<Punishment>> ipBans = new ConcurrentHashMap<>();
    private final Map<String, Punishment> addresses = new ConcurrentHashMap<>();
    private final Map<UUID, Punishment> mutes = new ConcurrentHashMap<>();

    public ModerationService(CrabUtilitiesVelocity plugin) throws SQLException {
        this.plugin = plugin;
        maintenanceFile = plugin.getDataDirectory().resolve("maintenance");
        maintenance = Files.exists(maintenanceFile);
        webhook = new DiscordWebhook(plugin.getConfig().getPunishmentWebhookUrl(), plugin.getLogger());
        repository = new PunishmentRepository(plugin.getPgWriter().getDataSource());
        repository.initialise(this::cache, p -> recent.put(p.id(), p));
    }

    public PunishmentRepository repository() {
        return repository;
    }

    private void cache(Punishment p) {
        if (p.type().equals("mute")) {
            update(mutes, p.uuid(), p);
        } else if (p.type().equals("ban")) {
            var index = p.ipBan() ? ipBans : bans;
            // Separate bans can overlap, particularly after an import.
            for (UUID uuid : p.banUuids()) {
                index.compute(uuid, (key, current) -> {
                    var next = current == null ? new ArrayList<Punishment>() : new ArrayList<>(current);
                    next.removeIf(old -> old.id() == p.id() || !old.active());
                    if (p.active()) next.add(p);
                    return next.isEmpty() ? null : List.copyOf(next);
                });
            }
            if (p.ipBan()) update(addresses, p.ipAddress(), p);
        }
    }

    private static <K> void update(Map<K, Punishment> entries, K key, Punishment p) {
        if (p.active()) entries.put(key, p);
        else entries.computeIfPresent(key, (k, current) -> current.id() == p.id() ? null : current);
    }

    private static <K> Punishment active(Map<K, Punishment> entries, K key) {
        Punishment current = entries.get(key);
        if (current == null || current.active()) return current;
        entries.remove(key, current);
        return null;
    }

    private static Punishment activeBan(Map<UUID, List<Punishment>> index, UUID uuid) {
        var entries = index.get(uuid);
        if (entries == null) return null;
        for (var p : entries) {
            if (p.active()) return p;
        }
        index.remove(uuid, entries);
        return null;
    }

    public Punishment mute(UUID uuid) {
        return active(mutes, uuid);
    }

    public boolean isPunished(UUID uuid) {
        return activeBan(bans, uuid) != null || activeBan(ipBans, uuid) != null || mute(uuid) != null;
    }

    private static String address(Player player) {
        return player.getRemoteAddress().getAddress().getHostAddress();
    }

    public Component denial(Player player) {
        if (maintenance && !player.hasPermission("crabutilities.maintenance.bypass")) {
            return ModerationMessages.maintenance();
        }
        Punishment ban = activeBan(bans, player.getUniqueId());
        if (ban == null) ban = activeBan(ipBans, player.getUniqueId());
        if (ban == null && !addresses.isEmpty()) ban = active(addresses, address(player));
        return ban == null ? null : notice(ban);
    }

    public void deliverWarnings(Player player) {
        if (!player.isActive()) return;
        try {
            repository.deliverWarnings(player.getUniqueId(), p -> player.sendMessage(notice(p)));
        } catch (SQLException e) {
            plugin.getLogger().error("Failed to load pending warnings", e);
        }
    }

    Stream<Punishment> suggestions(String command) {
        return switch (command) {
            case "unban" -> bans.values().stream().flatMap(List::stream).filter(Punishment::active).distinct();
            case "unbanip" -> ipBans.values().stream().flatMap(List::stream).filter(Punishment::active).distinct();
            case "unmute" -> mutes.values().stream().filter(Punishment::active);
            case "unwarn" -> recent.values().stream().filter(p -> p.type().equals("warning") && p.active());
            case "editpunishment" -> recent.descendingMap().values().stream().filter(p -> p.removedAt() == null);
            case "history" -> recent.descendingMap().values().stream();
            default -> Stream.empty();
        };
    }

    void dispatch(CommandSource source, String command, String input) {
        submit(source, () -> execute(source, command, input));
    }

    @FunctionalInterface
    private interface Operation {
        void run() throws SQLException, IOException;
    }

    // Serialise staff mutations on the database pool. Login and chat only read
    // the committed maps and never wait for JDBC, Discord or another command.
    private void submit(CommandSource source, Operation operation) {
        if (!plugin.runDatabaseTask("moderation", () -> {
            synchronized (this) {
                if (source instanceof Player player && !player.isActive()) return;
                if (this != plugin.getModeration()) {
                    source.sendMessage(error("Moderation reloaded. Please try again."));
                    return;
                }
                try {
                    operation.run();
                } catch (IllegalArgumentException e) {
                    source.sendMessage(error(e.getMessage()));
                } catch (SQLException | IOException e) {
                    plugin.getLogger().error("Moderation operation failed", e);
                    source.sendMessage(error("Unable to save or load moderation data."));
                }
            }
        })) source.sendMessage(error("Moderation is busy. Please try again."));
    }

    private void execute(CommandSource source, String command, String input) throws SQLException, IOException {
        if (command.equals("maintenance")) {
            maintenance(source, input);
            return;
        }
        if (command.equals("history")) {
            if (!(source instanceof Player player) || input.isBlank()) {
                throw new IllegalArgumentException("Usage in game: /history <player>");
            }
            var target = target(input, plugin.getServer().getPlayer(input).orElse(null), Lookup.HISTORY);
            if (target == null) throw new IllegalArgumentException("Player does not exist.");
            showHistory(player, target.uuid(), target.name(), 0);
            return;
        }
        if (command.equals("editpunishment")) {
            if (!(source instanceof Player player)) {
                throw new IllegalArgumentException("Open the punishment editor in game.");
            }
            int id;
            try {
                id = Integer.parseInt(input.startsWith("#") ? input.substring(1) : input);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Usage in game: /editpunishment <id>");
            }
            var p = repository.find(id);
            if (p == null || p.removedAt() != null) throw new IllegalArgumentException("Punishment not found or removed.");
            plugin.getPunishmentEditor().open(player, p);
            return;
        }

        boolean undo = command.startsWith("un");
        boolean temporary = command.startsWith("temp");
        boolean ip = command.endsWith("ip");
        String type = switch (command) {
            case "warn", "unwarn" -> "warning";
            case "kick" -> "kick";
            case "mute", "tempmute", "unmute" -> "mute";
            default -> "ban";
        };
        String[] parts = input.split("\\s+", 2);
        if (input.isEmpty() || (!undo && parts.length < 2)) {
            throw new IllegalArgumentException("Usage: /" + command + " <player> "
                    + (temporary ? "<time> " : "") + (undo ? "[reason]" : "<reason>"));
        }
        String reason = parts.length == 2 ? parts[1] : null;
        Long duration = null;
        if (temporary) {
            try {
                var parsed = PunishmentDuration.parse(reason);
                duration = parsed.seconds();
                reason = parsed.reason();
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Enter a duration such as 1d30m followed by a reason.");
            }
        }
        if (reason != null) validateReason(reason);
        Player online = plugin.getServer().getPlayer(parts[0]).orElse(null);
        if (online == null && type.equals("kick")) throw new IllegalArgumentException("Error: Player not found.");
        Target target = target(parts[0], online, undo ? Lookup.UNDO : Lookup.ISSUE);
        if (target == null && (command.equals("ban") || command.equals("tempban"))) {
            banUnseen(source, parts[0], reason, duration);
            return;
        }
        if (target == null) throw new IllegalArgumentException("Player does not exist.");
        if (undo) {
            String actor = source instanceof Player player ? player.getUsername() : "Console";
            if (type.equals("ban") && activeBan(ip ? ipBans : bans, target.uuid()) == null
                    && activeBan(ip ? bans : ipBans, target.uuid()) != null) {
                source.sendMessage(error("Use /" + (ip ? "unban " : "unbanip "))
                        .append(ModerationMessages.name(target.name())).append(error(".")));
                return;
            }
            var p = repository.remove(target.uuid(), type, ip, actor, reason);
            if (p == null) {
                source.sendMessage(error("No matching active punishment for ")
                        .append(ModerationMessages.name(target.name())).append(error(".")));
                return;
            }
            announce(source, p, actor);
            return;
        }
        issue(source, target, type, reason, duration, ip, online == null);
    }

    private Target target(String name, Player online, Lookup purpose) throws SQLException {
        if (online != null) return new Target(online.getUniqueId(), online.getUsername(), address(online));
        return repository.lookup(name, purpose);
    }

    private void banUnseen(CommandSource source, String name, String reason, Long duration) throws SQLException {
        if (!name.matches("[a-zA-Z0-9_]{3,16}")) throw new IllegalArgumentException("Invalid Minecraft username.");
        if (!plugin.getServer().getConfiguration().isOnlineMode()) {
            var target = new Target(UuidUtils.generateOfflinePlayerUuid(name), name, null);
            issue(source, target, "ban", reason, duration, false, true);
            return;
        }

        // Never hold the moderation lock or a database connection while waiting for Mojang.
        MinecraftProfile.lookup(name).whenComplete((target, failure) -> submit(source, () -> {
            if (!source.hasPermission(duration == null ? "crabutilities.ban" : "crabutilities.tempban")) {
                throw new IllegalArgumentException("You don't have permission!");
            }
            if (failure != null) throw new IllegalArgumentException("Could not verify that account. Please try again.");
            if (target == null) throw new IllegalArgumentException("Minecraft account not found.");
            issue(source, target, "ban", reason, duration, false, true);
        }));
    }

    private void issue(CommandSource source, Target target, String type, String reason, Long duration,
                       boolean ip, boolean offline) throws SQLException {
        if (ip && target.address() == null) throw new IllegalArgumentException("No recorded address for this player.");
        if (type.equals("ban") && (activeBan(ip ? ipBans : bans, target.uuid()) != null
                || ip && active(addresses, target.address()) != null)) {
            throw new IllegalArgumentException("Player is already banned!");
        }
        if (type.equals("mute") && mute(target.uuid()) != null) {
            throw new IllegalArgumentException("Player is already muted!");
        }
        String actor = source instanceof Player player ? player.getUsername() : "Console";
        var p = repository.issue(target, type, reason, actor, duration, ip, offline && type.equals("warning"));
        announce(source, p, actor);
    }

    private void announce(CommandSource source, Punishment p, String actor) {
        apply(p, null, actor);

        String server = source instanceof Player player ? player.getCurrentServer()
                .map(s -> s.getServerInfo().getName()).orElse("Proxy") : "Proxy";
        Component message = PunishmentMessages.broadcast(p, server);
        source.sendMessage(message);
        for (Player viewer : plugin.getServer().getAllPlayers()) {
            if (viewer != source && viewer.hasPermission("crabutilities.punishments.notify")) viewer.sendMessage(message);
        }
    }

    private void showHistory(Player player, UUID uuid, String name, int page) throws SQLException {
        int size = PunishmentEdit.PAGE_SIZE;
        var rows = repository.history(uuid, page * size, size + 1);
        boolean hasNext = rows.size() > size;
        plugin.getPunishmentEditor().openHistory(player, uuid, name, page, hasNext,
                hasNext ? rows.subList(0, size) : rows);
    }

    static boolean canUndo(Player player, Punishment p) {
        return p.active() && switch (p.type()) {
            case "ban" -> player.hasPermission(p.ipBan() ? "crabutilities.unbanip" : "crabutilities.unban");
            case "mute" -> player.hasPermission("crabutilities.unmute");
            case "warning" -> player.hasPermission("crabutilities.unwarn");
            default -> false;
        };
    }

    void historyAction(Player player, UUID uuid, String name, int page, boolean hasNext, List<Punishment> entries,
                       PunishmentEdit.Save choice) {
        submit(player, () -> {
            if (!player.hasPermission("crabutilities.history")) {
                throw new IllegalArgumentException("You don't have permission!");
            }
            if (entries.isEmpty()) return;
            if (choice.action().equals("next") && hasNext || choice.action().equals("previous") && page > 0) {
                int destination = choice.action().equals("next") ? page + 1 : page - 1;
                showHistory(player, uuid, name, destination);
                return;
            }
            if (choice.index() < 0 || choice.index() >= entries.size()) return;
            var original = entries.get(choice.index());
            if (choice.action().equals("edit")) {
                if (!player.hasPermission("crabutilities.editpunishment") || original.removedAt() != null) {
                    throw new IllegalArgumentException("You cannot edit this punishment.");
                }
                plugin.getPunishmentEditor().open(player, original);
            } else if (choice.action().equals("undo")) {
                if (!canUndo(player, original)) throw new IllegalArgumentException("You cannot undo this punishment.");
                String reason = choice.reason().isBlank() ? null : choice.reason().strip();
                if (reason != null) validateReason(reason);
                var removed = repository.remove(original, player.getUsername(), reason);
                if (removed == null) throw new IllegalArgumentException("This punishment has changed. Reopen its history.");
                announce(player, removed, player.getUsername());
                showHistory(player, uuid, name, page);
            }
        });
    }

    private static void validateReason(String reason) {
        if (reason.isBlank() || reason.length() > PunishmentEdit.MAX_REASON
                || reason.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Enter a reason of 1 to 512 characters.");
        }
    }

    public void saveEdit(Player player, Punishment original, String reason, String duration) {
        submit(player, () -> {
            if (!player.hasPermission("crabutilities.editpunishment")) {
                throw new IllegalArgumentException("You don't have permission!");
            }
            validateReason(reason);
            Long expires = original.expiresAt();
            if (!duration.isBlank()) {
                if (!original.active() || !(original.type().equals("ban") || original.type().equals("mute"))) {
                    throw new IllegalArgumentException("Only active bans and mutes have an editable duration.");
                }
                try {
                    expires = duration.equalsIgnoreCase("permanent") ? null
                            : Instant.now().getEpochSecond() + PunishmentDuration.parseTime(duration);
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException("Enter a duration such as 1d30m or permanent.");
                }
            }
            if (reason.equals(original.reason()) && Objects.equals(expires, original.expiresAt())) {
                throw new IllegalArgumentException("No changes to save.");
            }
            var updated = repository.edit(original, reason, expires);
            if (updated == null) throw new IllegalArgumentException("This punishment has changed. Reopen it before editing.");
            apply(updated, original, player.getUsername());
            player.sendMessage(Component.text("Punishment ", NamedTextColor.GREEN)
                    .append(ModerationMessages.punishmentId(updated.id())).append(Component.text(" modified successfully.")));
        });
    }

    private void apply(Punishment p, Punishment previous, String actor) {
        cache(p);
        recent.put(p.id(), p);
        if (recent.size() > PunishmentRepository.RECENT_LIMIT) recent.pollFirstEntry();
        var server = plugin.getServer();
        if (p.type().equals("mute")) {
            server.getPlayer(p.uuid()).ifPresent(player -> {
                plugin.getChatBridge().syncMute(player);
                if (p.active()) player.sendMessage(notice(p));
            });
        } else if (p.type().equals("ban") && p.active()) {
            var message = notice(p);
            for (UUID uuid : p.banUuids()) {
                server.getPlayer(uuid).ifPresent(player -> player.disconnect(message));
            }
            if (p.ipBan()) {
                for (Player player : server.getAllPlayers()) {
                    if (address(player).equals(p.ipAddress()) && !p.banUuids().contains(player.getUniqueId())) {
                        player.disconnect(message);
                    }
                }
            }
        } else if (previous == null && p.removedAt() == null) {
            if (p.type().equals("kick")) server.getPlayer(p.uuid()).ifPresent(player -> player.disconnect(notice(p)));
            if (p.type().equals("warning")) server.getPlayer(p.uuid()).ifPresent(player -> player.sendMessage(notice(p)));
        }
        PunishmentLog.send(webhook, p, previous, actor);
    }

    private void maintenance(CommandSource source, String input) throws IOException {
        boolean enable = switch (input.toLowerCase(Locale.ROOT)) {
            case "" -> !maintenance;
            case "on" -> true;
            case "off" -> false;
            case "status" -> maintenance;
            default -> throw new IllegalArgumentException("Usage: /maintenance [on|off|status]");
        };
        if (enable != maintenance) {
            if (enable) Files.createFile(maintenanceFile);
            else Files.deleteIfExists(maintenanceFile);
            maintenance = enable;
            if (enable) {
                for (Player player : plugin.getServer().getAllPlayers()) {
                    if (!player.hasPermission("crabutilities.maintenance.bypass")) {
                        player.disconnect(ModerationMessages.maintenance());
                    }
                }
            }
        }
        source.sendMessage(Component.text("Maintenance mode " + (enable ? "enabled." : "disabled."),
                enable ? ModerationMessages.ORANGE : NamedTextColor.GREEN));
    }
}
