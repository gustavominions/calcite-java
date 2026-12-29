package calcite.world;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** Block-state emission, dampening and face occlusion from the Calcite 26.4.1 tables. */
public final class LightStates {
    public static final int DOWN = 0, UP = 1, NORTH = 2, SOUTH = 3, WEST = 4, EAST = 5;
    private static final int MAGIC = 0x434c5431;
    private static final int STOCK = 37840;
    private final short[] properties;
    private final int facePaletteSize;
    private final byte[] occlusionByFacePair;
    private final boolean[] customShapes;

    private LightStates(short[] properties, long[] faces, long[] occlusions) {
        this.properties = properties;
        customShapes = new boolean[0];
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

    private LightStates(short[] properties, int facePaletteSize, byte[] occlusionByFacePair, boolean[] customShapes) {
        this.properties = properties;
        this.facePaletteSize = facePaletteSize;
        this.occlusionByFacePair = occlusionByFacePair;
        this.customShapes = customShapes;
    }

    public static LightStates vanilla26_4_1() { return VanillaHolder.INSTANCE; }

    /** One detached appended row with inherited template faces and optional native light/shape flags. */
    public record CustomState(int template, Integer opacity, Integer emission,
                              Boolean occludes, Boolean shapeOccludes) {
        public CustomState(int template,Integer opacity,Integer emission){this(template,opacity,emission,null,null);}
        public CustomState {
            Objects.checkIndex(template, STOCK);
            if ((opacity != null && (opacity < 0 || opacity > 15))
                    || (emission != null && (emission < 0 || emission > 15)))
                throw new IllegalArgumentException("custom light values must be 0..15");
        }
    }

    public LightStates withAppendedStates(List<CustomState> added) {
        var rows = List.copyOf(added);
        if (rows.isEmpty()) return this;
        var next = Arrays.copyOf(properties, Math.addExact(properties.length, rows.size()));
        var shapes = Arrays.copyOf(customShapes, next.length - STOCK);
        int at = properties.length;
        for (var row : rows) {
            int template = properties(row.template());
            int opacity = row.opacity() == null ? template & 15 : row.opacity();
            int emission = row.emission() == null ? template >>> 4 & 15 : row.emission();
            // Native LightStates.with_table uses the template's original face row,
            // then masks it out unless CAN_OCCLUDE and SHAPE_FOR_LIGHT_OCCLUSION.
            // In the pinned 26.4.1 export, every face row suppressed by either
            // stock flag is already zero (the generator verifies that invariant).
            // Therefore enabling a previously disabled flag cannot reveal a
            // hidden nonzero template face row in this version.
            int face = (Boolean.FALSE.equals(row.occludes()) || Boolean.FALSE.equals(row.shapeOccludes()))
                    ? 0 : template & ~255;
            next[at] = (short) (face | (emission << 4) | opacity);
            shapes[at - STOCK] = row.shapeOccludes() == null ? usesShape(row.template()) : row.shapeOccludes();
            at++;
        }
        return new LightStates(next, facePaletteSize, occlusionByFacePair, shapes);
    }

    private static final class VanillaHolder {
        static final LightStates INSTANCE = load();

        private static LightStates load() {
            try (InputStream raw = LightStates.class.getResourceAsStream("light-26.4.1.bin");
                 DataInputStream in = new DataInputStream(Objects.requireNonNull(raw, "26.4.1 light table"))) {
                if (in.readInt() != MAGIC || in.readInt() != STOCK)
                    throw new IOException("invalid 26.4.1 light table header");
                int facesCount = in.readUnsignedShort(), shapeCount = in.readUnsignedShort();
                if (facesCount < 1 || facesCount > 255 || shapeCount < 1 || shapeCount > 64)
                    throw new IOException("invalid 26.4.1 light table dimensions");
                short[] properties = new short[STOCK];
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
    boolean usesShape(int state) {
        Objects.checkIndex(state, properties.length);
        return state < STOCK ? LightStateChanges.stockUsesShape(state) : customShapes[state - STOCK];
    }
    boolean occludedProperties(int from, int to, int direction) {
        return (occlusionByFacePair[(from >>> 8) * facePaletteSize + (to >>> 8)] & (1 << direction)) != 0;
    }
}
