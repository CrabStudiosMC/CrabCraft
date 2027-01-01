package crabcraft.net.crabUtilities.chatbridge;

import crabcraft.net.crabUtilities.BridgeCodec;

import java.util.UUID;

public final class ChatBridgeProtocol {
    public static final String CHANNEL = "crabcraft:chat_bridge";
    private static final BridgeCodec CODEC = new BridgeCodec(28_000, false);
    private static final int PRIVATE = 1, REPLY = 2, STAFF = 3, DELIVERY = 4;
    // ID 5 was used by the retired staff chat prefix.
    private static final int MUTE_STATE = 6, MUTE_REQUEST = 7;

    private ChatBridgeProtocol() {}

    public sealed interface Packet {}
    public record PrivateRequest(String target, String content) implements Packet {}
    public record ReplyRequest(String content) implements Packet {}
    public record StaffRequest(String content) implements Packet {}
    public record MuteRequest() implements Packet {}
    public sealed interface PlayerPacket extends Packet { UUID playerId(); }
    public record Delivery(UUID playerId, String content) implements PlayerPacket {}
    // No reason clears a mute. No expiry means a permanent mute.
    public record MuteState(UUID playerId, String reason, Long expiresAt) implements PlayerPacket {}

    public static byte[] privateRequest(String target, String message) {
        return CODEC.encode(PRIVATE, out -> {
            out.text(target);
            out.text(message);
        });
    }

    public static byte[] replyRequest(String message) {
        return CODEC.encode(REPLY, out -> out.text(message));
    }

    public static byte[] staffRequest(String componentJson) {
        return CODEC.encode(STAFF, out -> out.text(componentJson));
    }

    public static byte[] delivery(UUID playerId, String componentJson) {
        return CODEC.encode(DELIVERY, out -> {
            out.uuid(playerId);
            out.text(componentJson);
        });
    }

    public static byte[] muteRequest() {
        return new byte[]{MUTE_REQUEST};
    }

    public static byte[] muteState(UUID playerId, String reason, Long expiresAt) {
        return CODEC.encode(MUTE_STATE, out -> {
            out.uuid(playerId);
            out.writeBoolean(reason != null);
            if (reason != null) {
                out.text(reason);
                out.writeLong(expiresAt == null ? 0 : expiresAt);
            }
        });
    }

    public static Packet decode(byte[] payload) {
        return CODEC.decode(payload, in -> switch (in.readUnsignedByte()) {
            case PRIVATE -> new PrivateRequest(in.text(), in.text());
            case REPLY -> new ReplyRequest(in.text());
            case STAFF -> new StaffRequest(in.text());
            case DELIVERY -> new Delivery(in.uuid(), in.text());
            case MUTE_REQUEST -> new MuteRequest();
            case MUTE_STATE -> {
                UUID id = in.uuid();
                if (!in.readBoolean()) yield new MuteState(id, null, null);
                String reason = in.text();
                long expiry = in.readLong();
                yield new MuteState(id, reason, expiry == 0 ? null : expiry);
            }
            default -> throw new IllegalArgumentException("Unknown chat bridge packet type");
        });
    }
}
