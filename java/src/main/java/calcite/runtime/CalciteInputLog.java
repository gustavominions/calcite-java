package calcite.runtime;

import calcite.wire.MinecraftProtocol;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** Calx input-log framing. Full record interpretation belongs to the replay owner. */
public final class CalciteInputLog {
    private static final byte[] MAGIC = "Calcite input log".getBytes(StandardCharsets.US_ASCII);
    public static final int VERSION = 9;

    private CalciteInputLog() {}

    public record Record(int tag, byte[] body) {
        public Record {
            if (tag < 0 || tag > 255) throw new IllegalArgumentException("not an input-log tag");
            body = body.clone();
        }
        @Override public byte[] body() { return body.clone(); }
    }

    public record Read(List<Record> records, Optional<List<ReplayPluginRoster.Plugin>> startupPlugins, int torn) {
        public Read {
            records = List.copyOf(records);
            startupPlugins = startupPlugins.map(List::copyOf);
        }
    }

    public static Read decode(byte[] bytes) throws ProtocolException {
        var input = new PacketReader(bytes);
        if (!Arrays.equals(input.bytes(MAGIC.length), MAGIC))
            throw new ProtocolException("not a Calcite input log");
        int version = input.varInt();
        if (version != VERSION) throw new ProtocolException("unsupported input-log version: " + version);
        byte[] gameBytes = input.byteArray(256);
        String game;
        try {
            game = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(gameBytes)).toString();
        } catch (CharacterCodingException bad) {
            throw new ProtocolException("invalid input-log game version", bad);
        }
        if (!MinecraftProtocol.VERSION_NAME.equals(game))
            throw new ProtocolException("input log was recorded with Minecraft " + game);

        var records = new ArrayList<Record>();
        List<ReplayPluginRoster.Plugin> roster = null;
        int torn = 0;
        while (input.remaining() > 0) {
            int left = input.remaining();
            int tag;
            byte[] body;
            try {
                tag = input.u8();
                body = input.byteArray(input.remaining());
            } catch (ProtocolException incompleteTail) {
                torn = left;
                break;
            }
            if (tag == ReplayPluginRoster.TAG) {
                if (roster != null) throw new ProtocolException("more than one startup plugin roster");
                roster = ReplayPluginRoster.decode(body);
            } else records.add(new Record(tag, body));
        }
        return new Read(records, Optional.ofNullable(roster), torn);
    }

    public static final class Recording {
        private PacketWriter output = new PacketWriter().raw(MAGIC).varInt(VERSION)
                .byteArray(MinecraftProtocol.VERSION_NAME.getBytes(StandardCharsets.UTF_8), 256);
        private boolean hasRoster;

        public void add(Record record) {
            if (record.tag == ReplayPluginRoster.TAG)
                throw new IllegalArgumentException("use startupPlugins for a roster record");
            write(record.tag, record.body);
        }

        public void startupPlugins(List<ReplayPluginRoster.Plugin> roster) {
            if (hasRoster) throw new IllegalStateException("startup plugin roster already recorded");
            write(ReplayPluginRoster.TAG, ReplayPluginRoster.encode(roster));
            hasRoster = true;
        }

        public byte[] take() {
            var bytes = output.toByteArray();
            output = new PacketWriter();
            return bytes;
        }

        private void write(int tag, byte[] body) {
            output.u8(tag).varInt(body.length).raw(body);
        }
    }
}
