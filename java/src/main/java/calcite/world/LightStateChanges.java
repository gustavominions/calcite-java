package calcite.world;

import java.io.DataInputStream;
import java.io.IOException;
import java.util.Objects;

/** Vanilla LightEngine.hasDifferentLightProperties, including shape-use flags. */
public final class LightStateChanges {
    private LightStateChanges() {}

    public static boolean differ(LightStates states, int before, int after) {
        if (before == after) return false;
        return states.dampening(before) != states.dampening(after) || states.emission(before) != states.emission(after)
                || states.usesShape(before) || states.usesShape(after);
    }

    static boolean stockUsesShape(int state) {
        Objects.checkIndex(state, 37840);
        return (Flags.DATA[state >>> 3] & (1 << (state & 7))) != 0;
    }

    private static final class Flags {
        static final byte[] DATA = load();
        private static byte[] load() {
            try (var resource = LightStateChanges.class.getResourceAsStream("light-check-flags-26.4.1.bin");
                 var in = new DataInputStream(Objects.requireNonNull(resource, "26.4.1 light check flags"))) {
                if (in.readInt() != 0x434c4331 || in.readInt() != 37840) throw new IOException("invalid light flag header");
                byte[] flags = in.readNBytes(4730);
                if (flags.length != 4730 || in.read() != -1) throw new IOException("invalid light flag data");
                return flags;
            } catch (IOException e) { throw new IllegalStateException("cannot read built-in light check flags", e); }
        }
    }
}
