package calcite.world;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Map;

/** Framed detached codec. Does not change the current-world Anvil writeback path. */
public final class ChunkNbtOracle {
    private ChunkNbtOracle() {}

    public static byte[] run(Map<String,Object> input) throws IOException {
        int min = integer(input.get("min_y"), "min_y"), count = integer(input.get("sections"), "sections");
        if ((min & 15) != 0 || min < -2032 || count < 1 || (long) min + (long)count * 16 > 2032)
            throw new IllegalArgumentException("`min_y` must be a multiple of 16 and the sections inside -2032 to 2032");
        if (!(input.get("snbt") instanceof String s)) throw new IllegalArgumentException("`snbt` must be a string");
        var log = new ArrayList<String>();
        ChunkNbtSnapshot.Problem thrown = null;
        byte[] written = null;
        try {
            var normalized = ChunkNbtSnapshot.normalize(ChunkSidecarNbt.snbt(s), min >> 4, count, log::add);
            if (normalized != null) {
                try { written = ChunkSidecarNbt.write(normalized); }
                catch (IOException unencodable) { throw new IllegalArgumentException("chunk NBT exceeds encoding bounds", unencodable); }
            }
        } catch (ChunkNbtSnapshot.Problem issue) { thrown = issue; }
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        out.writeInt(log.size());
        for (String msg : log) {
            out.writeByte(2);
            text(out,msg);
        }
        if (thrown != null) {
            out.writeByte(2);
            text(out,thrown.type());
            text(out,thrown.getMessage());
        } else if (written != null) {
            out.writeByte(1);
            out.writeInt(written.length);
            out.write(written);
        } else out.writeByte(0);
        return bytes.toByteArray();
    }

    private static int integer(Object value, String key) {
        if (!(value instanceof Long number) || number < Integer.MIN_VALUE || number > Integer.MAX_VALUE)
            throw new IllegalArgumentException("`" + key + "` must be a 32-bit integer");
        return number.intValue();
    }

    private static void text(DataOutputStream out, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
    }
}
