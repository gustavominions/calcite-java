package calcite.plugin;

import calcite.wire.PacketReader;
import java.io.IOException;
import java.util.Arrays;
import static calcite.wire.NbtCodec.*;

/** Bounded canonical NBT from a trusted owner's stack snapshot; not an item-registry validator. */
public final class CalciteV1ItemSnapshot {
    private static final int MAX_BYTES = 1024;
    private static final Limits LIMITS = new Limits(32, 512, MAX_BYTES, 512);
    private final byte[] wire;
    private final CompoundTag tag;

    public CalciteV1ItemSnapshot(byte[] wire) {
        if (wire.length == 0 || wire.length > MAX_BYTES) throw new IllegalArgumentException("item snapshot size");
        this.wire = wire.clone();
        try {
            var reader = new PacketReader(this.wire);
            Tag parsed = readNetwork(reader, LIMITS);
            reader.finish();
            if (!(parsed instanceof CompoundTag compound) || !Arrays.equals(writeNetwork(compound), this.wire))
                throw new IllegalArgumentException("item snapshot must be canonical compound bytes");
            tag = compound;
        } catch (IOException ex) {
            throw new IllegalArgumentException("invalid item snapshot bytes", ex);
        }
    }

    /** For known copy-only consumers inside the plugin package. */
    byte[] wire() { return wire; }
    CompoundTag tag() { return tag; }
}
