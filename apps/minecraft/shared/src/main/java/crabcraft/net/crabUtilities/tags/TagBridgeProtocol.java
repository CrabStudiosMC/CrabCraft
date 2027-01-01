package crabcraft.net.crabUtilities.tags;

import crabcraft.net.crabUtilities.BridgeCodec;

import java.io.IOException;
import java.util.ArrayList;
import java.util.UUID;

/** Only server responses carry a player identity. */
public final class TagBridgeProtocol {
    public static final String CHANNEL = "crabcraft:tags";
    private static final BridgeCodec CODEC = new BridgeCodec(4096, true);
    private static final int VERSION = 1;
    private static final int QUERY = 0, SELECT = 1, RESULT = 2, STATE = 3;
    private static final int MAX_TAGS = 128;

    private TagBridgeProtocol() {}

    public enum Status { OK, NOT_OWNED, DISABLED, UNKNOWN_TAG, STALE_STATE, UNAVAILABLE, ROLE_MANAGED }
    private static final Status[] STATUSES = Status.values();

    public sealed interface Packet {}
    public sealed interface Request extends Packet { UUID requestId(); }
    public record Query(UUID requestId) implements Request {}
    public record Select(UUID requestId, String selectedTagId, long expectedRevision) implements Request {
        public Select {
            if (expectedRevision < 0) throw new IllegalArgumentException("Negative tag revision");
            if (selectedTagId != null) TagDefinition.validateId(selectedTagId);
        }
    }

    public sealed interface Response extends Packet { UUID playerId(); }
    public record State(TagSnapshot snapshot) implements Response {
        public UUID playerId() { return snapshot.playerId(); }
    }
    public record Result(UUID requestId, UUID playerId, Status status, TagSnapshot snapshot) implements Response {
        public Result {
            if (status == null || (snapshot == null && status != Status.UNAVAILABLE)
                    || (snapshot != null && !snapshot.playerId().equals(playerId))) {
                throw new IllegalArgumentException("Invalid tag result");
            }
        }
    }

    public static byte[] query(UUID requestId) {
        return CODEC.encode(VERSION, out -> {
            out.writeByte(QUERY);
            out.uuid(requestId);
        });
    }

    public static byte[] select(UUID requestId, String selectedTagId, long expectedRevision) {
        var select = new Select(requestId, selectedTagId, expectedRevision);
        return CODEC.encode(VERSION, out -> {
            out.writeByte(SELECT);
            out.uuid(select.requestId());
            nullable(out, select.selectedTagId());
            out.writeLong(select.expectedRevision());
        });
    }

    public static byte[] result(UUID requestId, Status status, TagSnapshot snapshot) {
        if (snapshot == null) throw new IllegalArgumentException("Result requires player identity");
        return result(requestId, snapshot.playerId(), status, snapshot);
    }

    public static byte[] result(UUID requestId, UUID playerId, Status status, TagSnapshot snapshot) {
        var result = new Result(requestId, playerId, status, snapshot);
        return CODEC.encode(VERSION, out -> {
            out.writeByte(RESULT);
            out.uuid(result.requestId());
            out.uuid(result.playerId());
            out.writeByte(result.status().ordinal());
            out.writeBoolean(result.snapshot() != null);
            if (result.snapshot() != null) writeSnapshot(out, result.snapshot());
        });
    }

    public static byte[] state(TagSnapshot snapshot) {
        return CODEC.encode(VERSION, out -> {
            out.writeByte(STATE);
            writeSnapshot(out, snapshot);
        });
    }

    public static Packet decode(byte[] payload) {
        return CODEC.decode(payload, in -> {
            if (in.readUnsignedByte() != VERSION) throw new IllegalArgumentException("Unknown tag protocol version");
            return switch (in.readUnsignedByte()) {
                case QUERY -> new Query(in.uuid());
                case SELECT -> new Select(in.uuid(), flag(in) ? in.text() : null, in.readLong());
                case RESULT -> {
                    UUID request = in.uuid();
                    UUID player = in.uuid();
                    int status = in.readUnsignedByte();
                    if (status >= STATUSES.length) throw new IllegalArgumentException("Unknown tag status");
                    yield new Result(request, player, STATUSES[status], flag(in) ? readSnapshot(in) : null);
                }
                case STATE -> new State(readSnapshot(in));
                default -> throw new IllegalArgumentException("Unknown tag packet type");
            };
        });
    }

    private static void writeSnapshot(BridgeCodec.Output out, TagSnapshot snapshot) throws IOException {
        if (snapshot == null || snapshot.ownedTags().size() > MAX_TAGS) {
            throw new IllegalArgumentException("Tag collection is too large");
        }
        out.uuid(snapshot.playerId());
        out.writeLong(snapshot.revision());
        nullable(out, snapshot.selectedTagId());
        out.writeInt(snapshot.ownedTags().size());
        for (TagDefinition tag : snapshot.ownedTags()) {
            out.text(tag.id());
            out.text(tag.name());
            out.text(tag.description());
            out.text(tag.glyphId());
            out.writeInt(tag.sortOrder());
            out.writeBoolean(tag.enabled());
        }
    }

    private static TagSnapshot readSnapshot(BridgeCodec.Input in) throws IOException {
        UUID player = in.uuid();
        long revision = in.readLong();
        String selected = flag(in) ? in.text() : null;
        int count = in.readInt();
        if (count < 0 || count > MAX_TAGS) throw new IllegalArgumentException("Invalid tag count");
        var tags = new ArrayList<TagDefinition>(count);
        for (int i = 0; i < count; i++) {
            tags.add(new TagDefinition(in.text(), in.text(), in.text(), in.text(), in.readInt(), flag(in)));
        }
        return new TagSnapshot(player, revision, selected, tags);
    }

    private static void nullable(BridgeCodec.Output out, String value) throws IOException {
        out.writeBoolean(value != null);
        if (value != null) out.text(value);
    }

    private static boolean flag(BridgeCodec.Input in) throws IOException {
        int value = in.readUnsignedByte();
        if (value > 1) throw new IllegalArgumentException("Invalid tag boolean");
        return value == 1;
    }
}
