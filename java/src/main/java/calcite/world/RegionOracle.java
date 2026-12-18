package calcite.world;

import calcite.world.AnvilRegionFile.FixtureDiagnostic;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Original v1 on-disk region protocol, restricted to its disposable temporary directory. */
public final class RegionOracle {
    private static final String FILE = "r.0.0.mca";
    private static final int MAX_OUTPUT_BYTES = 128 << 20;
    private RegionOracle() {}

    public static byte[] run(Map<String, Object> input, List<byte[]> blobs) throws IOException {
        var ops = array(input.get("ops"));
        if (ops.size() > 4096) throw new IllegalArgumentException("region fixture operation budget exceeded");
        Path directory = Files.createTempDirectory("calcite-region-oracle-");
        try {
            return runIn(directory, ops, blobs);
        } finally {
            try (var walk = Files.walk(directory)) {
                for (var path : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static byte[] runIn(Path directory, List<?> ops, List<byte[]> blobs) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(new OutputStream() {
            @Override public void write(int b) throws IOException {
                require(1);
                bytes.write(b);
            }
            @Override public void write(byte[] src, int off, int len) throws IOException {
                require(len);
                bytes.write(src,off,len);
            }
            private void require(int length) throws IOException {
                if (length > MAX_OUTPUT_BYTES - bytes.size()) throw new IOException("region fixture output budget exceeded");
            }
        });
        var logs = new ArrayList<FixtureDiagnostic>();
        AnvilRegionFile region = null;
        try {
            for (int i = 0; i < ops.size(); i++) {
                var op = new Op(array(ops.get(i)), i);
                logs.clear();
                switch (op.name()) {
                    case "put" -> {
                        op.expect(1);
                        Files.write(directory.resolve(FILE),op.blob(blobs,1));
                    }
                    case "put_external" -> {
                        op.expect(3);
                        String name = new ChunkPos(op.integer(1),op.integer(2)).externalFilename();
                        Files.write(directory.resolve(name),op.blob(blobs,3));
                    }
                    case "open" -> {
                        op.expect(0);
                        if (region != null) region.close();
                        region = AnvilRegionFile.openFixture(directory,logs::add);
                    }
                    case "write" -> {
                        op.expect(3);
                        op.open(region).writeFixture(op.position(),op.blob(blobs,3));
                    }
                    case "clear" -> {
                        op.expect(2);
                        op.open(region).clear(op.position(),1);
                    }
                    case "has" -> {
                        op.expect(2);
                        boolean has = op.open(region).hasChunk(op.position());
                        writeLogs(out,logs);
                        out.writeBoolean(has);
                        continue;
                    }
                    case "read" -> {
                        op.expect(2);
                        var file = op.open(region);
                        ChunkPos pos = op.position();
                        Optional<byte[]> payload;
                        try {
                            payload = file.readFixture(pos);
                        } catch (IOException failure) {
                            writeLogs(out,logs);
                            out.writeByte(2);
                            text(out,failure.getClass().getSimpleName());
                            continue;
                        }
                        writeLogs(out,logs);
                        if (payload.isEmpty()) out.writeByte(0);
                        else {
                            out.writeByte(1);
                            out.writeInt(payload.get().length);
                            out.write(payload.get());
                        }
                        continue;
                    }
                    case "close" -> {
                        op.expect(0);
                        op.open(region).close();
                        region = null;
                        writeLogs(out,logs);
                        files(out,directory);
                        continue;
                    }
                    default -> throw op.error("no operation `" + op.name() + "`");
                }
                writeLogs(out,logs);
            }
        } finally {
            if (region != null) region.close();
        }
        return bytes.toByteArray();
    }

    private static void files(DataOutputStream out, Path directory) throws IOException {
        try (var list = Files.list(directory)) {
            var entries = list.sorted(Comparator.comparing(p -> p.getFileName().toString())).toList();
            out.writeInt(entries.size());
            for (var entry : entries) {
                String name = entry.getFileName().toString();
                if (Files.size(entry) > MAX_OUTPUT_BYTES) throw new IOException("region fixture file budget exceeded");
                var raw = Files.readAllBytes(entry);
                if (name.equals(FILE)) for (int p = 4096; p + 4 <= Math.min(raw.length,8192); p += 4) {
                    boolean set = (raw[p] | raw[p + 1] | raw[p + 2] | raw[p + 3]) != 0;
                    raw[p] = raw[p + 1] = raw[p + 2] = 0;
                    raw[p + 3] = (byte)(set ? 1 : 0);
                }
                text(out,name);
                out.writeInt(raw.length);
                out.write(raw);
            }
        }
    }

    private static void writeLogs(DataOutputStream out, List<FixtureDiagnostic> logs) throws IOException {
        out.writeInt(logs.size());
        for (var log : logs) {
            out.writeByte(log.severity());
            text(out,log.message());
        }
    }

    private static void text(DataOutputStream out,String value) throws IOException {
        byte[] utf8 = value.getBytes(StandardCharsets.UTF_8);
        out.writeInt(utf8.length);
        out.write(utf8);
    }

    private static List<?> array(Object value) {
        if (!(value instanceof List<?> list)) throw new IllegalArgumentException("expected array");
        return list;
    }

    private record Op(List<?> args,int index) {
        String name() {
            if (args.isEmpty() || !(args.getFirst() instanceof String name)) throw error("must be a non-empty array named by a string");
            return name;
        }
        void expect(int n) {
            if (args.size() != n+1) throw error("`" + name() + "` takes " + n + " arguments");
        }
        int integer(int i) {
            if (!(args.get(i) instanceof Long n) || n < Integer.MIN_VALUE || n > Integer.MAX_VALUE)
                throw error("argument " + i + " must be a 32-bit integer");
            return n.intValue();
        }
        ChunkPos position() {
            int x=integer(1), z=integer(2);
            if (x<0 || x>31 || z<0 || z>31) throw error("a chunk in r.0.0.mca has x and z from 0 to 31");
            return new ChunkPos(x,z);
        }
        byte[] blob(List<byte[]> blobs,int at) {
            int n=integer(at);
            if (n<0 || n>=blobs.size()) throw error("there's no blob " + n);
            return blobs.get(n);
        }
        AnvilRegionFile open(AnvilRegionFile region) {
            if (region==null) throw error("no region file is open");
            return region;
        }
        IllegalArgumentException error(String message) { return new IllegalArgumentException("operation " + index + ": " + message); }
    }
}
