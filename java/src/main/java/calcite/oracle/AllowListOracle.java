package calcite.oracle;

import calcite.world.SymlinkAllowList;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The rig tests lexical target matching without creating, resolving or following links. */
final class AllowListOracle {
    private AllowListOracle() {}

    static byte[] run(Map<String, Object> input, List<byte[]> blobs) throws IOException {
        if (blobs.size() > 1) throw new IllegalArgumentException("one blob at most, the file");
        if (!(input.get("paths") instanceof List<?> values)) throw new IllegalArgumentException("paths must be an array");
        var targets = new ArrayList<Path>();
        for (int i = 0; i < values.size(); i++) {
            if (!(values.get(i) instanceof String value)) throw new IllegalArgumentException("path " + i + " must be a string");
            var p = Path.of(value);
            if (value.isEmpty() || !value.equals(p.toString())) {
                throw new IllegalArgumentException("path " + i + ": isn't a path as Java writes one");
            }
            targets.add(p);
        }
        var loaded = SymlinkAllowList.load(blobs.isEmpty() ? null : blobs.getFirst());
        var buffer = new ByteArrayOutputStream();
        var out = new DataOutputStream(buffer);
        log(out, loaded.errors());
        for (var target : targets) {
            var result = loaded.list().matches(target);
            log(out, result.errors());
            out.writeBoolean(result.allowed());
        }
        return buffer.toByteArray();
    }

    private static void log(DataOutputStream out, List<String> errors) throws IOException {
        out.writeInt(errors.size());
        for (var error : errors) {
            out.writeByte(2);
            byte[] text = error.getBytes(StandardCharsets.UTF_8);
            out.writeInt(text.length);
            out.write(text);
        }
    }
}
