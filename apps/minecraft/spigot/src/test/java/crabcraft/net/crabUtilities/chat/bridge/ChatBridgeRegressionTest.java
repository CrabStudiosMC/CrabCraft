package crabcraft.net.crabUtilities.chat.bridge;

import crabcraft.net.crabUtilities.chatbridge.ChatBridgeProtocol;

import java.util.Arrays;
import java.util.UUID;

final class ChatBridgeRegressionTest {

    public static void main(String[] args) {
        checkCommandParsing();
        checkProtocolRoundTrips();
        rejectMalformedPackets();
    }

    private static void checkCommandParsing() {
        ChatCommandParser.Parsed message =
                ChatCommandParser.parse("/msg \"Crab Lord\" hello [i]");
        check(message.type() == ChatCommandParser.Type.PRIVATE,
                "/msg was not recognised");
        check("Crab Lord".equals(message.target()),
                "quoted nickname was not preserved");
        check("hello [i]".equals(message.message()),
                "private-message body was changed");

        String marker = "<cmd=123e4567-e89b-12d3-a456-426614174000:[inv]:>";
        ChatCommandParser.Parsed reply = ChatCommandParser.parse("/r " + marker);
        check(reply.type() == ChatCommandParser.Type.REPLY
                        && marker.equals(reply.message()),
                "InteractiveChat command marker was not preserved");

        ChatCommandParser.Parsed staff =
                ChatCommandParser.parse("/crabutilities:staffchat hello");
        check(staff.type() == ChatCommandParser.Type.STAFF
                        && "hello".equals(staff.message()),
                "namespaced staff-chat command was not parsed");

        check(!ChatCommandParser.parse("/essentials:msg Alex hello").recognised(),
                "another plugin's namespaced command was intercepted");
        check(!ChatCommandParser.parse("/msg Alex").valid(),
                "message without a body was accepted");
        check(!ChatCommandParser.parse("/msg \"Unclosed Alex hello").valid(),
                "unclosed quoted nickname was accepted");
    }

    private static void checkProtocolRoundTrips() {
        var request = ChatBridgeProtocol.decode(ChatBridgeProtocol.privateRequest("Crab Lord", "hello 🦀 [i]"));
        check(request.equals(new ChatBridgeProtocol.PrivateRequest("Crab Lord", "hello 🦀 [i]")),
                "private request type or payload changed");

        UUID playerId = UUID.randomUUID();
        String componentJson = "{\"text\":\"hello\",\"font\":\"crabcraft:emoji\"}";
        var delivery = ChatBridgeProtocol.decode(ChatBridgeProtocol.delivery(playerId, componentJson));
        check(delivery.equals(new ChatBridgeProtocol.Delivery(playerId, componentJson)),
                "component delivery did not round-trip");
        String staffJson = "{\"text\":\"# " + UUID.randomUUID() + "\"}";
        check(ChatBridgeProtocol.decode(ChatBridgeProtocol.staffRequest(staffJson))
                .equals(new ChatBridgeProtocol.StaffRequest(staffJson)), "staff command content did not round-trip");
        check(ChatBridgeProtocol.decode(ChatBridgeProtocol.replyRequest("🦀"))
                .equals(new ChatBridgeProtocol.ReplyRequest("🦀")), "reply did not round-trip");
        check(ChatBridgeProtocol.decode(ChatBridgeProtocol.muteRequest()) instanceof ChatBridgeProtocol.MuteRequest,
                "mute request did not round-trip");
        for (Long expiry : new Long[] {null, Long.MAX_VALUE}) {
            check(ChatBridgeProtocol.decode(ChatBridgeProtocol.muteState(playerId, "reason", expiry))
                    .equals(new ChatBridgeProtocol.MuteState(playerId, "reason", expiry)), "mute expiry changed");
        }
        check(ChatBridgeProtocol.decode(ChatBridgeProtocol.muteState(playerId, null, 1L))
                .equals(new ChatBridgeProtocol.MuteState(playerId, null, null)), "cleared mute retained expiry");
    }

    private static void rejectMalformedPackets() {
        byte[] reply = ChatBridgeProtocol.replyRequest("abc");
        check(Arrays.equals(reply, new byte[]{2, 0, 0, 0, 3, 97, 98, 99}), "legacy reply framing changed");
        for (byte[] invalid : new byte[][]{null, {}, {5}, {7, 0}, {3, -1, -1, -1, -1}, new byte[30_001],
                Arrays.copyOf(reply, reply.length - 1), Arrays.copyOf(reply, reply.length + 1)}) {
            try {
                ChatBridgeProtocol.decode(invalid);
                throw new AssertionError("Accepted malformed bridge packet");
            } catch (IllegalArgumentException expected) {}
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
