package calcite.world;

import java.util.Arrays;
import java.util.Objects;

/** One 16³ light section, y/z/x ordering and the low nibble first; port of world/light.calx. */
public final class NibbleLayer {
    public static final int SIZE = 4096;
    public static final int BYTE_SIZE = SIZE / 2;
    private int fill;
    private byte[] bytes;
    // An explicitly supplied all-zero array was present on disk/the wire, not absent.
    private boolean explicitZero;

    public NibbleLayer(int value) { fillWith(value); }
    public static NibbleLayer fromBytes(byte[] bytes) { return make(bytes, false); }

    /** Requires a freshly allocated layer owned exclusively by the caller. */
    static NibbleLayer fromOwnedBytes(byte[] bytes) { return make(bytes, true); }

    private static NibbleLayer make(byte[] bytes, boolean owned) {
        if (bytes.length != BYTE_SIZE) throw new IllegalArgumentException("light data must have 2048 bytes");
        NibbleLayer layer = new NibbleLayer(0);
        layer.bytes = owned ? bytes : bytes.clone();
        layer.compact();
        return layer;
    }
    public static int index(int x, int y, int z) {
        Objects.checkIndex(x, 16); Objects.checkIndex(y, 16); Objects.checkIndex(z, 16);
        return y << 8 | z << 4 | x;
    }
    public int get(int x, int y, int z) { return get(index(x, y, z)); }
    public int get(int index) {
        Objects.checkIndex(index, SIZE);
        return bytes == null ? fill : (bytes[index >>> 1] >>> ((index & 1) << 2)) & 15;
    }
    public void set(int x, int y, int z, int value) { set(index(x, y, z), value); }
    public void set(int index, int value) {
        Objects.checkIndex(index, SIZE);
        materialize();
        int shift = (index & 1) << 2;
        int pos = index >>> 1;
        bytes[pos] = (byte) ((bytes[pos] & ~(15 << shift)) | ((value & 15) << shift));
    }
    public void setSlice(int y, int value) {
        Objects.checkIndex(y, 16);
        materialize();
        Arrays.fill(bytes, y * 128, (y + 1) * 128, (byte) ((value & 15) * 17));
    }
    public void fillWith(int value) {
        if ((value & ~15) != 0) throw new IllegalArgumentException("light fill must be a nibble");
        fill = value; bytes = null; explicitZero = false;
    }
    public boolean isEmpty() { return bytes == null && fill == 0 && !explicitZero; }
    public boolean hasLight() {
        if (bytes == null) return fill != 0;
        for (byte value : bytes) if (value != 0) return true;
        return false;
    }
    public byte[] toBytes() {
        if (bytes != null) return bytes.clone();
        byte[] out = new byte[BYTE_SIZE];
        if (fill != 0) Arrays.fill(out, (byte) (fill * 17));
        return out;
    }
    public NibbleLayer copy() {
        NibbleLayer result = new NibbleLayer(fill);
        result.explicitZero = explicitZero;
        result.bytes = bytes == null ? null : bytes.clone();
        return result;
    }
    public NibbleLayer repeatFirst() {
        if (bytes == null) return copy();
        byte[] repeated = new byte[BYTE_SIZE];
        for (int i = 0; i < BYTE_SIZE; i += 128) System.arraycopy(bytes, 0, repeated, i, 128);
        return fromOwnedBytes(repeated);
    }
    private void materialize() {
        if (bytes != null) return;
        bytes = toBytes();
    }
    private void compact() {
        int first = bytes[0] & 255;
        int value = first & 15;
        if (first != value * 17) return;
        for (byte b : bytes) if ((b & 255) != first) return;
        bytes = null; fill = value; explicitZero = value == 0;
    }
}
