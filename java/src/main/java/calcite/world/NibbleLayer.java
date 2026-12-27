package calcite.world;

import java.util.Arrays;
import java.util.Objects;

/** One 16³ light section, y/z/x ordering and the low nibble first; port of world/light.calx. */
public final class NibbleLayer {
    public static final int SIZE = 4096;
    public static final int BYTE_SIZE = SIZE / 2;
    private int fill;
    private byte[] bytes;
    // CAL-1820: horizontally uniform sections need only one nibble per Y.
    // A nonuniform voxel edit expands this owner-local image, not its copies.
    private byte[] slices;
    // An explicitly supplied all-zero array was present on disk/the wire, not absent.
    private boolean explicitZero;

    public NibbleLayer(int value) { fillWith(value); }
    public static NibbleLayer fromBytes(byte[] bytes) {
        if (bytes.length != BYTE_SIZE) throw new IllegalArgumentException("light data must have 2048 bytes");
        NibbleLayer layer = new NibbleLayer(0);
        layer.bytes = bytes.clone();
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
        if (bytes != null) return (bytes[index >>> 1] >>> ((index & 1) << 2)) & 15;
        return slices == null ? fill : slices[index >>> 8];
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
        if (slices != null) { slices[y] = (byte) (value & 15); return; }
        materialize();
        Arrays.fill(bytes, y * 128, (y + 1) * 128, (byte) ((value & 15) * 17));
    }
    public void fillWith(int value) {
        if ((value & ~15) != 0) throw new IllegalArgumentException("light fill must be a nibble");
        fill = value; bytes = null; slices = null; explicitZero = false;
    }
    public boolean isEmpty() { return bytes == null && slices == null && fill == 0 && !explicitZero; }
    public boolean hasLight() {
        if (bytes == null && slices == null) return fill != 0;
        for (byte value : bytes == null ? slices : bytes) if (value != 0) return true;
        return false;
    }
    public byte[] toBytes() {
        if (bytes != null) return bytes.clone();
        byte[] out = new byte[BYTE_SIZE];
        if (slices != null) {
            for (int y = 0; y < 16; y++)
                Arrays.fill(out, y * 128, (y + 1) * 128, (byte) (slices[y] * 17));
        } else if (fill != 0) Arrays.fill(out, (byte) (fill * 17));
        return out;
    }
    public NibbleLayer copy() {
        NibbleLayer result = new NibbleLayer(fill);
        result.explicitZero = explicitZero;
        result.bytes = bytes == null ? null : bytes.clone();
        result.slices = slices == null ? null : slices.clone();
        return result;
    }
    public NibbleLayer repeatFirst() {
        if (slices != null) {
            var repeated = new NibbleLayer(slices[0]);
            repeated.explicitZero = slices[0] == 0;
            return repeated;
        }
        if (bytes == null) return copy();
        byte[] repeated = new byte[BYTE_SIZE];
        for (int i = 0; i < BYTE_SIZE; i += 128) System.arraycopy(bytes, 0, repeated, i, 128);
        return fromBytes(repeated);
    }
    private void materialize() {
        if (bytes != null) return;
        bytes = toBytes();
        slices = null;
    }
    private void compact() {
        // Native even_layer: every 128-byte row must have equal low/high
        // nibbles and match its own first byte. Nothing requires Y rows
        // to match each other.
        int first = bytes[0] & 255;
        boolean constant = true;
        for (int start = 0; start < BYTE_SIZE; start += 128) {
            int row = bytes[start] & 255;
            if (row != (row & 15) * 17) return;
            constant &= row == first;
            for (int i = start + 1; i < start + 128; i++)
                if ((bytes[i] & 255) != row) return;
        }
        if (constant) {
            fill = first & 15;
            explicitZero = fill == 0;
        } else {
            slices = new byte[16];
            for (int y = 0; y < 16; y++) slices[y] = (byte) (bytes[y * 128] & 15);
        }
        bytes = null;
    }
}
