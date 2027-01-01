package crabcraft.net.crabUtilities;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Shared length-prefixed UTF-8 and UUID framing for plugin messages. */
public record BridgeCodec(int maxStringBytes, boolean strictUtf8) {
    private static final int MAX_PAYLOAD_BYTES = 30_000;

    public interface Encoder { void write(Output out) throws IOException; }
    public interface Decoder<T> { T read(Input in) throws IOException; }

    public byte[] encode(int header, Encoder writer) {
        var bytes = new ByteArrayOutputStream();
        try (var out = new Output(bytes)) {
            out.writeByte(header);
            writer.write(out);
            if (bytes.size() > MAX_PAYLOAD_BYTES) throw new IllegalArgumentException("Bridge payload is too large");
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Cannot encode bridge payload", e);
        }
    }

    public <T> T decode(byte[] payload, Decoder<T> reader) {
        if (payload == null || payload.length == 0 || payload.length > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("Invalid bridge payload length");
        }
        try (var in = new Input(payload)) {
            T packet = reader.read(in);
            if (in.available() != 0) throw new IllegalArgumentException("Trailing bridge data");
            return packet;
        } catch (IOException e) {
            throw new IllegalArgumentException("Malformed bridge payload", e);
        }
    }

    public final class Output extends DataOutputStream {
        private Output(ByteArrayOutputStream bytes) { super(bytes); }

        public void uuid(UUID id) throws IOException {
            if (id == null) throw new IllegalArgumentException("Missing UUID");
            writeLong(id.getMostSignificantBits());
            writeLong(id.getLeastSignificantBits());
        }

        public void text(String value) throws IOException {
            if (value == null) throw new IllegalArgumentException("Missing text");
            byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > maxStringBytes) throw new IllegalArgumentException("Bridge text too large");
            writeInt(bytes.length);
            write(bytes);
        }
    }

    public final class Input extends DataInputStream {
        private Input(byte[] bytes) { super(new ByteArrayInputStream(bytes)); }

        public UUID uuid() throws IOException { return new UUID(readLong(), readLong()); }

        public String text() throws IOException {
            int length = readInt();
            if (length < 0 || length > maxStringBytes || length > available()) {
                throw new IllegalArgumentException("Invalid bridge text length");
            }
            byte[] bytes = readNBytes(length);
            return strictUtf8 ? StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
                    : new String(bytes, StandardCharsets.UTF_8);
        }
    }
}
