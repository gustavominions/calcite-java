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
    public static final int PLUGIN_PLAYER_FILE = 69;
    public static final int STARTUP_PARALLEL_REGIONS = 77;

    private CalciteInputLog() {}

    public record Record(int tag, byte[] body) {
        public Record {
            if (tag < 0 || tag > 255) throw new IllegalArgumentException("not an input-log tag");
            body = body.clone();
        }
        /** Compare a stage key without copying a potentially large saved-starts answer for each poll. */
        boolean startsWith(byte[] key) {
            return body.length>=key.length && Arrays.equals(body,0,key.length,key,0,key.length);
        }
        @Override public byte[] body() { return body.clone(); }
    }

    /** A plugin player-file read, retained in the order in which it occurred. */
    public record PlayerFile(String key, byte[] data) {
        public PlayerFile {
            java.util.Objects.requireNonNull(key);
            data = data.clone();
        }
        @Override public byte[] data() { return data.clone(); }
    }

    public record Read(List<Record> records, Optional<List<ReplayPluginRoster.Plugin>> startupPlugins,
                       List<PlayerFile> playerFiles, boolean parallelRegions, int torn) {
        public Read(List<Record> records,Optional<List<ReplayPluginRoster.Plugin>> startupPlugins,List<PlayerFile> playerFiles,int torn){
            this(records,startupPlugins,playerFiles,false,torn);
        }
        public Read {
            records = List.copyOf(records);
            startupPlugins = startupPlugins.map(List::copyOf);
            playerFiles = List.copyOf(playerFiles);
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
        var playerFiles = new ArrayList<PlayerFile>();
        List<ReplayPluginRoster.Plugin> roster = null;
        int torn = 0;
        boolean parallelRegions=false;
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
            } else if(tag==STARTUP_PARALLEL_REGIONS){
                if(body.length!=0)throw new ProtocolException("invalid parallel regions record");
                parallelRegions=true;
            } else if (tag == PLUGIN_PLAYER_FILE) {
                var file = new PacketReader(body);
                String key = file.string(1024);
                playerFiles.add(new PlayerFile(key, file.bytes(file.remaining())));
            } else records.add(new Record(tag, body));
        }
        return new Read(records, Optional.ofNullable(roster), playerFiles, parallelRegions, torn);
    }

    public static final class Recording {
        private PacketWriter output = new PacketWriter().raw(MAGIC).varInt(VERSION)
                .byteArray(MinecraftProtocol.VERSION_NAME.getBytes(StandardCharsets.UTF_8), 256);
        private boolean hasRoster,hasRegionsSetting;

        public void add(Record record) {
            if (record.tag == ReplayPluginRoster.TAG)
                throw new IllegalArgumentException("use startupPlugins for a roster record");
            if(record.tag==STARTUP_PARALLEL_REGIONS)
                throw new IllegalArgumentException("use startupParallelRegions for regional setting");
            if (record.tag == PLUGIN_PLAYER_FILE)
                throw new IllegalArgumentException("use playerFile for a plugin player-file record");
            write(record.tag, record.body);
        }

        public void startupPlugins(List<ReplayPluginRoster.Plugin> roster) {
            if (hasRoster) throw new IllegalStateException("startup plugin roster already recorded");
            write(ReplayPluginRoster.TAG, ReplayPluginRoster.encode(roster));
            hasRoster = true;
        }

        /** Native tag 77 has no payload and is written only when enabled. */
        public void startupParallelRegions(boolean enabled){
            if(hasRegionsSetting)throw new IllegalStateException("startup regional setting already recorded");
            if(enabled)write(STARTUP_PARALLEL_REGIONS,new byte[0]);
            hasRegionsSetting=true;
        }

        public void playerFile(PlayerFile file) {
            var body = new PacketWriter().string(file.key, 1024).raw(file.data).toByteArray();
            write(PLUGIN_PLAYER_FILE, body);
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
