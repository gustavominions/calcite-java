package calcite.world;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Objects;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.InflaterInputStream;

/** The vanilla Anvil compression IDs, independent of the NBT payload. */
public enum AnvilCompression {
    GZIP(1), DEFLATE(2), STORED(3), LZ4(4);
    public static final int MAX_INFLATED_BYTES = 32 * 1024 * 1024;
    static final int MAX_COMPRESSED_BYTES = 40 * 1024 * 1024;

    private final int id;
    AnvilCompression(int id) { this.id = id; }
    public int id() { return id; }

    public static AnvilCompression fromId(int id) throws IOException {
        return switch (id) {
            case 1 -> GZIP;
            case 2 -> DEFLATE;
            case 3 -> STORED;
            case 4 -> LZ4;
            default -> throw new IOException("unsupported Anvil compression " + id);
        };
    }
    public static AnvilCompression configured(String option) {
        return switch (option) {
            case "none" -> STORED;
            case "lz4" -> LZ4;
            case "deflate" -> DEFLATE;
            default -> throw new IllegalArgumentException("unknown region-file-compression: " + option);
        };
    }
    public byte[] compress(byte[] raw) throws IOException {
        Objects.requireNonNull(raw, "raw");
        if (raw.length > MAX_INFLATED_BYTES) throw new IOException("chunk exceeds uncompressed size limit");
        if (this == STORED) return raw.clone();
        if (this == LZ4) return Lz4RegionBlocks.writeBlocks(raw);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (OutputStream stream = this == GZIP ? new GZIPOutputStream(bytes) : new DeflaterOutputStream(bytes)) {
            stream.write(raw);
        }
        return bytes.toByteArray();
    }
    public byte[] decompress(byte[] data) throws IOException {
        return decode(data, false);
    }
    /** Decodes a newly allocated, exclusively owned disk record. Never pass caller-owned bytes. */
    byte[] decompressOwned(byte[] data) throws IOException {
        return decode(data, true);
    }
    private byte[] decode(byte[] data, boolean owned) throws IOException {
        Objects.requireNonNull(data, "data");
        if (data.length > MAX_COMPRESSED_BYTES) throw new IOException("chunk exceeds compressed size limit");
        if (this == STORED) {
            if (data.length > MAX_INFLATED_BYTES) throw new IOException("stored chunk exceeds size limit");
            return owned ? data : data.clone();
        }
        if (this == LZ4) return Lz4RegionBlocks.readBlocks(data, MAX_INFLATED_BYTES);
        ByteArrayInputStream bytes = new ByteArrayInputStream(data);
        try (InputStream stream = this == GZIP ? new GZIPInputStream(bytes) : new InflaterInputStream(bytes)) {
            return readBounded(stream, MAX_INFLATED_BYTES);
        }
    }
    static byte[] readBounded(InputStream source, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] block = new byte[8192];
        int length;
        while ((length = source.read(block)) != -1) {
            if (length > limit - out.size()) throw new IOException("chunk stream exceeds size limit");
            out.write(block, 0, length);
        }
        return out.toByteArray();
    }
}
