package crabcraft.net.crabUtilities.velocity;

import com.velocitypowered.api.proxy.Player;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.node.types.InheritanceNode;
import org.slf4j.Logger;

/** Keeps optional API types out of Guice's plugin scan and Velocity's listener scan. */
final class LuckPermsAltGroups {
    private static final String ALT_GROUP = "alt";

    private final LuckPerms api = LuckPermsProvider.get();
    private final Logger logger;

    LuckPermsAltGroups(Logger logger) {
        this.logger = logger;
    }

    void sync(Player player, boolean isAlt) {
        var playerId = player.getUniqueId();
        api.getUserManager().modifyUser(playerId, user -> {
            if (!player.isActive()) return;
            var group = InheritanceNode.builder(ALT_GROUP).build();
            if (isAlt) user.data().add(group);
            else user.data().remove(group);
        }).whenComplete((ignored, error) -> {
            if (error != null) {
                logger.error("Failed to synchronise '{}' group for {} ({})",
                        ALT_GROUP, player.getUsername(), playerId, error);
            } else if (isAlt && player.isActive()) {
                logger.info("Alt account {} ({}) assigned '{}' group",
                        player.getUsername(), playerId, ALT_GROUP);
            }
        });
    }
}
