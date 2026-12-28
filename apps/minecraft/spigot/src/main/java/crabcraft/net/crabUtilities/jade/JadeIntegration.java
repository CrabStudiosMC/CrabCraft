package crabcraft.net.crabUtilities.jade;

import crabcraft.net.crabUtilities.CrabMessages;
import crabcraft.net.crabUtilities.jade.protocol.JadeProtocol;
import crabcraft.net.crabUtilities.jade.protocol.JadeProtocol.ClientSession;
import io.netty.channel.Channel;
import net.minecraft.server.level.ServerPlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.ServerLoadEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

public final class JadeIntegration implements Listener, CommandExecutor {

    // Paper replaces the game listener and ServerPlayer, but keeps the transport.
    // A disconnect during configuration must not retain the transport or its player.
    private final Map<Channel, PendingSession> pending = new WeakHashMap<>();
    private record PendingSession(UUID playerId, ClientSession session) {}

    @EventHandler
    public void onPlayerQuit(@NotNull PlayerQuitEvent event) {
        var player = ((CraftPlayer) event.getPlayer()).getHandle();
        if (isReconfiguration(event.getReason())) {
            pause(player);
        } else {
            JadeProtocol.onPlayerLeave(player);
        }
    }

    static boolean isReconfiguration(PlayerQuitEvent.QuitReason reason) {
        // Paper added this reason in 26.4.1 build 93. Older builds lack the enum constant.
        return "RECONFIGURATION".equals(reason.name());
    }

    @EventHandler
    public void onPlayerJoin(@NotNull PlayerJoinEvent event) {
        restore(((CraftPlayer) event.getPlayer()).getHandle());
    }

    void pause(ServerPlayer player) {
        ClientSession session = JadeProtocol.onPlayerLeave(player);
        if (session != null && player.connection != null) {
            remember(player.connection.connection.channel, player.getUUID(), session);
        }
    }

    void restore(ServerPlayer player) {
        if (player.connection == null) return;
        ClientSession session = resume(player.connection.connection.channel, player.getUUID());
        if (session != null) JadeProtocol.restoreSession(player, session);
    }

    void remember(Channel connection, UUID id, ClientSession session) {
        if (connection != null && session.protocol() > 0) {
            pending.put(connection, new PendingSession(id, session));
        }
    }

    @Nullable ClientSession resume(Channel connection, UUID id) {
        PendingSession saved = pending.remove(connection);
        return saved != null && saved.playerId().equals(id) ? saved.session() : null;
    }

    @EventHandler
    public void onServerLoad(@NotNull ServerLoadEvent event) {
        if (event.getType() == ServerLoadEvent.LoadType.RELOAD) {
            JadeProtocol.onServerReload();
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(CrabMessages.error("Only players can use this command."));
            return true;
        }
        if (JadeProtocol.resendHandshake(((CraftPlayer) player).getHandle())) {
            player.sendMessage(CrabMessages.success("Jade handshake resent."));
        } else {
            player.sendMessage(CrabMessages.error("Reconnect with a compatible Jade client to complete the handshake."));
        }
        return true;
    }
}
