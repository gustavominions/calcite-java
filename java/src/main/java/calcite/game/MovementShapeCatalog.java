package calcite.game;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;

/** Upstream Calcite's generated 26.4.1 empty-context voxel shapes and block movement factors. */
public final class MovementShapeCatalog {
    public static final String RESOURCE = "/calcite/game/movement-shapes-26.4.1.bin";
    private final int[] states;
    private final ShapeCollision.Shape[] shapes;
    private final int[] factorBlocks;
    private final float[] factors;
    private final boolean pinnedStock;

    private MovementShapeCatalog(int[] states, ShapeCollision.Shape[] shapes, int[] factorBlocks, float[] factors, boolean pinnedStock) {
        this.states = states;
        this.shapes = shapes;
        this.factorBlocks = factorBlocks;
        this.factors = factors;
        this.pinnedStock = pinnedStock;
    }

    public record BlockFactors(float friction, float speedFactor, float jumpFactor,
                               float bounceRestitution, float fallDistanceReduction) {
        public static final BlockFactors DEFAULT = new BlockFactors(0.6F, 1.0F, 1.0F, 0.0F, 0.0F);
    }

    public static MovementShapeCatalog builtin() throws IOException {
        try (InputStream in = MovementShapeCatalog.class.getResourceAsStream(RESOURCE)) {
            if (in == null) throw new IOException("Movement catalog missing: " + RESOURCE);
            byte[] bytes = in.readAllBytes();
            return read(new java.io.ByteArrayInputStream(bytes), pinned(bytes));
        }
    }

    private static boolean pinned(byte[] bytes) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes))
                    .equals("ffd8ab62e87601c401773316837ae726fbc33acf0ece86b5a02c9d67e4a81250");
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    public static MovementShapeCatalog read(InputStream in) throws IOException {
        return read(in, false);
    }

    private static MovementShapeCatalog read(InputStream in, boolean pinnedStock) throws IOException {
        var input = new DataInputStream(in);
        if (input.readInt() != 0x43474D31) throw new IOException("Movement catalog has invalid identifier");
        int[] states = shorts(input);
        int[] boxStarts = shorts(input);
        int[] boxes = bytes(input);
        int[] gridStarts = shorts(input);
        int[] lines = bytes(input);
        int[] blocks = ints(input);
        int[] factorBits = ints(input);
        if (input.read() != -1 || boxStarts.length < 2
                || (boxStarts.length - 1) * 3 + 1 != gridStarts.length
                || boxes.length % 6 != 0 || blocks.length * 5 != factorBits.length) {
            throw new IOException("Movement catalog has invalid table dimensions");
        }
        starts(boxStarts, boxes.length / 6);
        starts(gridStarts, lines.length);
        int count = boxStarts.length - 1;
        for (int id : states) if (id < 0 || id >= count) throw new IOException("Movement catalog shape out of range");
        for (int i = 1; i < blocks.length; i++) {
            if (blocks[i] <= blocks[i - 1]) throw new IOException("Movement block factors not sorted");
        }
        var shapes = new ShapeCollision.Shape[count];
        for (int i = 0; i < count; i++) {
            var parts = new ArrayList<Aabb>(boxStarts[i + 1] - boxStarts[i]);
            for (int j = boxStarts[i] * 6; j < boxStarts[i + 1] * 6; j += 6) {
                parts.add(new Aabb(units(boxes[j]), units(boxes[j + 1]), units(boxes[j + 2]),
                        units(boxes[j + 3]), units(boxes[j + 4]), units(boxes[j + 5])));
            }
            double[][] axes = new double[3][];
            for (int k = 0; k < 3; k++) {
                int at = i * 3 + k;
                axes[k] = new double[gridStarts[at + 1] - gridStarts[at]];
                for (int j = 0; j < axes[k].length; j++) axes[k][j] = units(lines[gridStarts[at] + j]);
            }
            shapes[i] = new ShapeCollision.Shape(parts, axes[0], axes[1], axes[2]);
        }
        var values = new float[factorBits.length];
        for (int i = 0; i < values.length; i++) values[i] = Float.intBitsToFloat(factorBits[i]);
        return new MovementShapeCatalog(states, shapes, blocks, values, pinnedStock);
    }

    private static void starts(int[] start, int expectedLast) throws IOException {
        if (start[0] != 0 || start[start.length - 1] != expectedLast) throw new IOException("Bad geometry offsets");
        for (int i = 1; i < start.length; i++) if (start[i] < start[i - 1]) throw new IOException("Bad geometry offsets");
    }

    private static int[] read(DataInputStream in, int width) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > 1_000_000) throw new IOException("Geometry table exceeding bounds");
        int[] out = new int[count];
        for (int i = 0; i < count; i++) {
            out[i] = switch (width) {
                case 1 -> in.readUnsignedByte();
                case 2 -> in.readUnsignedShort();
                case 4 -> in.readInt();
                default -> throw new IllegalArgumentException("width");
            };
        }
        return out;
    }

    private static int[] bytes(DataInputStream in) throws IOException { return read(in, 1); }
    private static int[] shorts(DataInputStream in) throws IOException { return read(in, 2); }
    private static int[] ints(DataInputStream in) throws IOException { return read(in, 4); }
    private static double units(int encoded) { return (encoded - 16) / 32.0; }

    public boolean pinnedStock() { return pinnedStock; }
    public int stateCount() { return states.length; }
    public int shapeCount() { return shapes.length; }
    public int shapeId(int state) { return states[state]; }
    public ShapeCollision.Shape byId(int shape) { return shapes[shape]; }
    public ShapeCollision.Shape byState(int state) { return byId(shapeId(state)); }

    public BlockFactors factors(int block) {
        int index = Arrays.binarySearch(factorBlocks, block);
        if (index < 0) return BlockFactors.DEFAULT;
        int i = index * 5;
        return new BlockFactors(factors[i], factors[i + 1], factors[i + 2], factors[i + 3], factors[i + 4]);
    }
}
