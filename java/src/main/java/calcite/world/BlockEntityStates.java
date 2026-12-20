package calcite.world;

import java.io.DataInputStream;
import java.io.IOException;
import java.util.Objects;

/** The pinned hasBlockEntity state flag; this is not block entity construction. */
public final class BlockEntityStates {
    private BlockEntityStates() {}

    public static boolean hasBlockEntity(int state) {
        Objects.checkIndex(state, 37840);
        return (Data.BITS[state >>> 3] & (1 << (state & 7))) != 0;
    }

    private static final class Data {
        static final byte[] BITS = load();
        private static byte[] load() {
            try (var stream = BlockEntityStates.class.getResourceAsStream("block-entity-states-26.4.1.bin");
                 var in = new DataInputStream(Objects.requireNonNull(stream, "26.4.1 block entity states"))) {
                if (in.readInt() != 0x42455331 || in.readInt() != 37840) throw new IOException("invalid block entity state header");
                var data = in.readNBytes(4730);
                if (data.length != 4730 || in.read() != -1) throw new IOException("invalid block entity state data");
                return data;
            } catch (IOException e) {
                throw new IllegalStateException("cannot read built-in block entity states", e);
            }
        }
    }
}
