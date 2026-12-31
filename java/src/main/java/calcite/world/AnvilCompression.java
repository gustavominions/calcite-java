package calcite.world;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Objects;
import java.util.Arrays;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.Deflater;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.InflaterInputStream;

/** The vanilla Anvil compression IDs, independent of the NBT payload. */
public enum AnvilCompression {
    GZIP(1), DEFLATE(2), STORED(3), LZ4(4);
    public static final int MAX_INFLATED_BYTES = 32 * 1024 * 1024;
    static final int MAX_COMPRESSED_BYTES = 40 * 1024 * 1024;

    /** A bounded stream exceeded its byte quota, rather than a generic I/O or format failure. */
    static final class SizeLimit extends IOException {
        SizeLimit(String message){super(message);}
    }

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
    /** Same default zlib stream as compress(DEFLATE), with an explicit
     * output cap for a private immutable inline region cut. No physical
     * owner has to reserve or publish an unbounded compressed body. */
    byte[] compressDeflateBounded(byte[] raw,int limit)throws IOException{
        Objects.requireNonNull(raw,"raw");
        if(this!=DEFLATE||limit<=0||limit>MAX_COMPRESSED_BYTES)throw new IllegalArgumentException("invalid bounded deflate limit");
        if(raw.length>MAX_INFLATED_BYTES)throw new IOException("chunk exceeds uncompressed size limit");
        var bytes=new ByteArrayOutputStream();
        var bounded=new OutputStream(){
            private void room(int count)throws IOException{
                if(count>limit-bytes.size())throw new SizeLimit("periodic terrain encoded body exceeds inline reservation");
            }
            @Override public void write(int b)throws IOException{room(1);bytes.write(b);}
            @Override public void write(byte[] b,int offset,int count)throws IOException{room(count);bytes.write(b,offset,count);}
        };
        try(var stream=new DeflaterOutputStream(bounded)){stream.write(raw);}
        return bytes.toByteArray();
    }
    /** Native encode_cached's reusable scratch, owned by one already-bounded
     * periodic stock pass. The returned bytes never alias the next row. */
    static final class BoundedDeflate implements AutoCloseable {
        private final Deflater stream=new Deflater(6);
        private byte[] scratch=new byte[512];
        private boolean closed;

        byte[] encode(byte[] raw,int limit)throws IOException{
            Objects.requireNonNull(raw,"raw");
            if(closed)throw new IllegalStateException("closed periodic deflate session");
            if(limit<=0||limit>MAX_COMPRESSED_BYTES)throw new IllegalArgumentException("invalid bounded deflate limit");
            if(raw.length>MAX_INFLATED_BYTES)throw new IOException("chunk exceeds uncompressed size limit");
            stream.reset();
            stream.setInput(raw);
            stream.finish();
            int size=0,capacityLimit=limit+1;
            while(!stream.finished()){
                if(size==scratch.length)scratch=Arrays.copyOf(scratch,Math.min(capacityLimit,scratch.length<<1));
                int produced=stream.deflate(scratch,size,Math.min(scratch.length,capacityLimit)-size);
                size+=produced;
                if(size>limit)throw new SizeLimit("periodic terrain encoded body exceeds inline reservation");
                if(produced==0&&!stream.finished())throw new IOException("periodic deflater made no progress");
            }
            return Arrays.copyOf(scratch,size);
        }
        @Override public void close(){if(!closed){closed=true;stream.end();}}
    }
    // The store refuses a decodable empty stream, not an arbitrary malformed record.
    boolean emptySave(byte[] data) {
        if (data.length == 0) return true;
        int n = data.length;
        if (this == STORED) return false;
        if (this == LZ4) {
            if (n >= 21 && (data[13] | data[14] | data[15] | data[16]) != 0) return false;
            try { return Lz4RegionBlocks.readBlocks(data, 0).length == 0; }
            catch (IOException invalid) { return false; }
        }
        // Usually the checksum/size rules out an empty stream without invoking the inflater.
        boolean zlib = this == DEFLATE;
        if (n >= (zlib ? 8 : 20)) {
            int start = zlib ? 2 : 10;
            boolean emptyTail = data[n-4] == 0 && data[n-3] == 0 && data[n-2] == 0 && data[n-1] == (zlib ? 1 : 0);
            boolean extra = zlib ? (data[1] & 32) != 0 : (data[3] & 30) != 0;
            int block = data[start] & 6;
            boolean emptyPrefix = block == 2 && (data[start+1] & 3) == 0
                    || block == 0 && data[start+1] == 0 && data[start+2] == 0
                    && data[start+3] == -1 && data[start+4] == -1;
            if (!emptyTail && !extra && !emptyPrefix) return false;
        }
        if (zlib) {
            var inflater = new java.util.zip.Inflater();
            try {
                inflater.setInput(data);
                return inflater.inflate(new byte[1]) == 0 && inflater.finished();
            } catch (java.util.zip.DataFormatException invalid) { return false; }
            finally { inflater.end(); }
        }
        try (var in = new GZIPInputStream(new ByteArrayInputStream(data))) { return in.read() == -1; }
        catch (IOException invalid) { return false; }
    }

    public byte[] decompress(byte[] data) throws IOException {
        Objects.requireNonNull(data, "data");
        if (data.length > MAX_COMPRESSED_BYTES) throw new IOException("chunk exceeds compressed size limit");
        if (this == STORED) {
            if (data.length > MAX_INFLATED_BYTES) throw new IOException("stored chunk exceeds size limit");
            return data.clone();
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
            if (length > limit - out.size()) throw new SizeLimit("chunk stream exceeds size limit");
            out.write(block, 0, length);
        }
        return out.toByteArray();
    }
}
