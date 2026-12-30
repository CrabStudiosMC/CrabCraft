package crabcraft.net.crabUtilities.chatbridge;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import java.util.function.Predicate;

public final class MessageLink {

    private MessageLink() {}

    public static Component playerName(Component displayName, String username, Predicate<String> usernameTaken) {
        String nickname = PlainTextComponentSerializer.plainText().serialize(displayName).trim();
        // /msg resolves account names before nicknames.
        boolean useNickname = !nickname.isBlank()
                && (nickname.equalsIgnoreCase(username) || !usernameTaken.test(nickname));
        return displayName.clickEvent(suggest(useNickname ? nickname : username));
    }

    public static ClickEvent suggest(String target) {
        return ClickEvent.suggestCommand("/msg " + StringArgumentType.escapeIfRequired(target) + " ");
    }
}
