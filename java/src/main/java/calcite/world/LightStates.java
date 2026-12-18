package calcite.world;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

/** Block-state emission, dampening and face occlusion from the Calcite 26.4.1 tables. */
public final class LightStates {
    public static final int DOWN = 0, UP = 1, NORTH = 2, SOUTH = 3, WEST = 4, EAST = 5;
    private static final int MAGIC = 0x434c5431;
    private final short[] properties;
    private final int facePaletteSize;
    private final byte[] occlusionByFacePair;

    private LightStates(short[] properties, long[] faces, long[] occlusions) {
        this.properties = properties;
        facePaletteSize = faces.length;
        occlusionByFacePair = new byte[faces.length * faces.length];
        for (int from = 0; from < faces.length; from++) {
            for (int to = 0; to < faces.length; to++) {
                int blocked = 0;
                for (int direction = 0; direction < 6; direction++) {
                    int a = (int) ((faces[from] >>> (direction * 6)) & 63);
                    int b = (int) ((faces[to] >>> ((direction ^ 1) * 6)) & 63);
                    if (a >= occlusions.length || b >= occlusions.length)
                        throw new IllegalArgumentException("invalid face code");
                    if ((occlusions[a] & (1L << b)) != 0) blocked |= 1 << direction;
                }
                occlusionByFacePair[from * faces.length + to] = (byte) blocked;
            }
        }
    }

    public static LightStates vanilla26_4_1() { return VanillaHolder.INSTANCE; }

    private static final class VanillaHolder {
        static final LightStates INSTANCE = load();

        private static LightStates load() {
            try (InputStream raw = LightStates.class.getResourceAsStream("light-26.4.1.bin");
                 DataInputStream in = new DataInputStream(Objects.requireNonNull(raw, "26.4.1 light table"))) {
                if (in.readInt() != MAGIC || in.readInt() != 37840)
                    throw new IOException("invalid 26.4.1 light table header");
                int facesCount = in.readUnsignedShort(), shapeCount = in.readUnsignedShort();
                if (facesCount < 1 || facesCount > 255 || shapeCount < 1 || shapeCount > 64)
                    throw new IOException("invalid 26.4.1 light table dimensions");
                short[] properties = new short[37840];
                for (int i = 0; i < properties.length; i++) {
                    properties[i] = in.readShort();
                    if ((Short.toUnsignedInt(properties[i]) >>> 8) >= facesCount)
                        throw new IOException("invalid state face index");
                }
                long[] faces = new long[facesCount], occlusions = new long[shapeCount];
                for (int i = 0; i < facesCount; i++) faces[i] = in.readLong();
                for (int i = 0; i < shapeCount; i++) occlusions[i] = in.readLong();
                if (in.read() != -1) throw new IOException("trailing light table bytes");
                return new LightStates(properties, faces, occlusions);
            } catch (IOException e) {
                throw new IllegalStateException("could not load the built-in 26.4.1 light table", e);
            }
        }
    }

    public int stateCount() { return properties.length; }
    public int dampening(int state) { return properties[state] & 15; }
    public int emission(int state) { return (properties[state] >>> 4) & 15; }
    public boolean occluded(int from, int to, int direction) {
        if (direction < 0 || direction >= 6) throw new IllegalArgumentException("invalid direction");
        return occludedProperties(properties[from], properties[to], direction);
    }
    int properties(int state) { return Short.toUnsignedInt(properties[state]); }
    boolean occludedProperties(int from, int to, int direction) {
        return (occlusionByFacePair[(from >>> 8) * facePaletteSize + (to >>> 8)] & (1 << direction)) != 0;
    }
}
