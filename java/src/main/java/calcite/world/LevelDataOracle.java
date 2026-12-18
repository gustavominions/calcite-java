package calcite.world;

import calcite.wire.NbtCodec;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Map;

/** Exact PrimaryLevelData load/serialize slice; file access is a separate caller concern. */
public final class LevelDataOracle {
    private LevelDataOracle() {}

    public static byte[] run(Map<String, Object> input) throws IOException {
        if (!(input.get("snbt") instanceof String text)) throw new IllegalArgumentException("snbt must be a string");
        var data = LevelData.parseSnbt(text);
        byte[] nbt = NbtCodec.writeNamed(new NbtCodec.Named("", data.write(0L)));
        return ByteBuffer.allocate(8 + nbt.length).putInt(0).putInt(nbt.length).put(nbt).array();
    }
}
