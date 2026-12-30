package crabcraft.net.crabUtilities.chat;

import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;

import java.lang.reflect.Method;

final class GlobalChatListenerRegressionTest {

    public static void main(String[] args) throws Exception {
        Method acceptedChat = GlobalChatListener.class
                .getDeclaredMethod("onAcceptedChat", AsyncChatEvent.class);
        EventHandler handler = acceptedChat.getAnnotation(EventHandler.class);
        check(handler != null, "accepted-chat handler lost its event handler annotation");
        check(handler.priority() == EventPriority.MONITOR,
                "global chat delivery can run before final moderation");
        check(handler.ignoreCancelled(),
                "cancelled chat could be delivered");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
