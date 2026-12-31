package calcite.wire;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.zip.GZIPInputStream;

/** Network (unnamed root) and named-root binary NBT. Not an SNBT parser. */
public final class NbtCodec {
    private NbtCodec() {}

    public record Limits(int depth, int tags, int bytes, int collectionLength) {
        public Limits {
            if (depth < 1 || depth > 128 || tags < 1 || bytes < 1 || collectionLength < 1) {
                throw new IllegalArgumentException("invalid NBT limits");
            }
        }
    }
    public static final Limits DEFAULT_LIMITS = new Limits(64, 65_536, 8 * 1024 * 1024, 1_048_576);

    public sealed interface Tag permits End, ByteTag, ShortTag, IntTag, LongTag, FloatTag, DoubleTag,
            ByteArrayTag, StringTag, ListTag, CompoundTag, IntArrayTag, LongArrayTag {
        int type();
    }

    public enum End implements Tag { INSTANCE; public int type() { return 0; } }
    public record ByteTag(byte value) implements Tag { public int type() { return 1; } }
    public record ShortTag(short value) implements Tag { public int type() { return 2; } }
    public record IntTag(int value) implements Tag { public int type() { return 3; } }
    public record LongTag(long value) implements Tag { public int type() { return 4; } }
    public record FloatTag(float value) implements Tag { public int type() { return 5; } }
    public record DoubleTag(double value) implements Tag { public int type() { return 6; } }

    public record ByteArrayTag(byte[] value) implements Tag {
        public ByteArrayTag { value = value.clone(); }
        @Override public byte[] value() { return value.clone(); }
        public int length() { return value.length; }
        public byte get(int index) { return value[index]; }
        public int type() { return 7; }
        @Override public boolean equals(Object o) { return o instanceof ByteArrayTag a && java.util.Arrays.equals(value, a.value); }
        @Override public int hashCode() { return java.util.Arrays.hashCode(value); }
    }

    public record StringTag(String value) implements Tag {
        public StringTag { Objects.requireNonNull(value); }
        public int type() { return 8; }
    }

    public record ListTag(int elementType, List<Tag> elements) implements Tag {
        public ListTag {
            elements = List.copyOf(elements);
            if (elementType < 0 || elementType > 12 || (elementType == 0 && !elements.isEmpty())
                    || elements.stream().anyMatch(e -> e.type() != elementType)) {
                throw new IllegalArgumentException("invalid list element types");
            }
        }
        public int type() { return 9; }
    }

    public record CompoundTag(Map<String, Tag> children) implements Tag {
        public CompoundTag {
            var copy = new LinkedHashMap<String, Tag>();
            for (var e : children.entrySet()) {
                Tag child = Objects.requireNonNull(e.getValue());
                if (child == End.INSTANCE) throw new IllegalArgumentException("End is not a compound value");
                copy.put(Objects.requireNonNull(e.getKey()), child);
            }
            children = Collections.unmodifiableMap(copy);
        }
        public int type() { return 10; }
    }

    public record IntArrayTag(int[] value) implements Tag {
        public IntArrayTag { value = value.clone(); }
        @Override public int[] value() { return value.clone(); }
        public int length() { return value.length; }
        public int get(int index) { return value[index]; }
        public int type() { return 11; }
        @Override public boolean equals(Object o) { return o instanceof IntArrayTag a && java.util.Arrays.equals(value, a.value); }
        @Override public int hashCode() { return java.util.Arrays.hashCode(value); }
    }

    public record LongArrayTag(long[] value) implements Tag {
        public LongArrayTag { value = value.clone(); }
        @Override public long[] value() { return value.clone(); }
        public int length() { return value.length; }
        public long get(int index) { return value[index]; }
        public int type() { return 12; }
        @Override public boolean equals(Object o) { return o instanceof LongArrayTag a && java.util.Arrays.equals(value, a.value); }
        @Override public int hashCode() { return java.util.Arrays.hashCode(value); }
    }

    public record Named(String name, Tag tag) {
        public Named { Objects.requireNonNull(name); Objects.requireNonNull(tag); }
    }

    // One parser for packet and storage roots. The packet reader keeps its
    // existing bounded ByteBuffer implementation; stored roots get a forward-only
    // stream reader whose byte budget is checked before consuming or allocating.
    interface ReadInput {
        int position();
        int remaining();
        int u8() throws IOException;
        int u16() throws IOException;
        short i16() throws IOException;
        int i32() throws IOException;
        long i64() throws IOException;
        float f32() throws IOException;
        double f64() throws IOException;
        byte[] bytes(int n) throws IOException;
    }

    // A storage byte ceiling is an I/O refusal, not necessarily corrupt metadata.
    // In particular level.dat recovery must not archive a merely oversized root.
    private static final class StoredByteLimit extends IOException {
        private static final long serialVersionUID=1L;
        StoredByteLimit(){super("stored NBT root exceeds configured byte budget");}
    }

    private static final class StoredInput implements ReadInput {
        private final DataInputStream in;
        private final int limit;
        private int read;
        private StoredUtf utf;
        StoredInput(InputStream in,int limit){this.in=new DataInputStream(in);this.limit=limit;}
        public int position(){return read;}
        public int remaining(){return limit-read;}
        private void consume(int count)throws IOException{
            if(count<0||count>remaining())throw new StoredByteLimit();
            read+=count;
        }
        public int u8()throws IOException{consume(1);return in.readUnsignedByte();}
        public int u16()throws IOException{consume(2);return in.readUnsignedShort();}
        public short i16()throws IOException{consume(2);return in.readShort();}
        public int i32()throws IOException{consume(4);return in.readInt();}
        public long i64()throws IOException{consume(8);return in.readLong();}
        public float f32()throws IOException{consume(4);return in.readFloat();}
        public double f64()throws IOException{consume(8);return in.readDouble();}
        public byte[] bytes(int n)throws IOException{
            consume(n);var bytes=new byte[n];in.readFully(bytes);return bytes;
        }
        String utf(int n)throws IOException{
            consume(n);
            if(utf==null)utf=new StoredUtf();
            return utf.read(in,n);
        }
    }

    /** One storage root's reusable modified-UTF decoder. The outer reader
     * has checked and charged the already-read u16 and its payload. Supply
     * that prefix locally, then let the JDK's readFully fill its own reused
     * buffers directly from the exact bounded stored input. No mark/reset,
     * extra payload copy or read-ahead change on the gzip source. */
    private static final class StoredUtf extends InputStream {
        private final DataInputStream decoder=new DataInputStream(this);
        private DataInputStream source;
        private int length,remaining,prefix;
        String read(DataInputStream source,int length)throws IOException{
            this.source=source;this.length=remaining=length;prefix=0;
            try{return decoder.readUTF();}
            finally{this.source=null;}
        }
        @Override public int read()throws IOException{
            if(prefix<2)return prefix++==0?length>>>8:length&255;
            if(remaining==0)return -1;
            int value=source.read();
            if(value>=0)remaining--;
            return value;
        }
        @Override public int read(byte[] target,int offset,int limit)throws IOException{
            Objects.checkFromIndexSize(offset,limit,target.length);
            if(limit==0)return 0;
            int copied=0;
            while(prefix<2&&copied<limit)target[offset+copied++]=(byte)read();
            if(copied==limit)return copied;
            if(remaining==0)return copied==0?-1:copied;
            int n=source.read(target,offset+copied,Math.min(limit-copied,remaining));
            if(n>0)remaining-=n;
            return n<0?(copied==0?-1:copied):copied+n;
        }
    }

    private static final class ReadBudget {
        private final ReadInput reader;
        private final Limits limits;
        private final int start;
        private int tags;
        private long heap=Long.MAX_VALUE;
        private void account(long bytes) throws ProtocolException {
            if(bytes>heap)throw new ProtocolException("NBT heap quota exceeded");
            heap-=bytes;
        }
        private ReadBudget(ReadInput reader, Limits limits) {
            this.reader = reader;
            this.limits = limits;
            start = reader.position();
        }
        private void checkBytes(int allowance) throws IOException {
            if (allowance > reader.remaining() || (long) reader.position() - start + allowance > limits.bytes()) {
                if(reader instanceof StoredInput)throw new StoredByteLimit();
                throw new ProtocolException("NBT exceeds available bytes or configured byte budget");
            }
        }
        private void tag(int depth) throws ProtocolException {
            if (depth > limits.depth() || ++tags > limits.tags()) throw new ProtocolException("NBT tag or depth budget exceeded");
        }
        private int count(int elementBytes) throws IOException {
            int n = reader.i32();
            if (n < 0 || n > limits.collectionLength())
                throw new ProtocolException("NBT collection exceeds configured limit: "+n+" x "+elementBytes);
            if ((long) n * elementBytes > Integer.MAX_VALUE) throw new ProtocolException("NBT collection byte count overflows");
            checkBytes(n * elementBytes);
            return n;
        }
        private String utf() throws IOException {
            int n = reader.u16();
            checkBytes(n);
            if(reader instanceof StoredInput stored)return stored.utf(n);
            byte[] wire = new byte[n + 2];
            wire[0] = (byte) (n >>> 8);
            wire[1] = (byte) n;
            System.arraycopy(reader.bytes(n), 0, wire, 2, n);
            try (var in = new DataInputStream(new ByteArrayInputStream(wire))) {
                return in.readUTF();
            }
        }
    }

    public static Tag readNetwork(byte[] payload) throws IOException {
        var reader = new PacketReader(payload);
        Tag tag = readNetwork(reader, DEFAULT_LIMITS);
        reader.finish();
        return tag;
    }

    public static Tag readNetwork(PacketReader reader, Limits limits) throws IOException {
        var budget = new ReadBudget(reader, limits);
        Tag result = readPayload(budget, reader.u8(), 0);
        budget.checkBytes(0);
        return result;
    }

    /** Reads a single unnamed tag, charging the native tag allocation quota as well as wire limits. */
    public static Tag readNetwork(byte[] payload,Limits limits,long heapQuota)throws IOException {
        if(heapQuota<0)throw new IllegalArgumentException("negative NBT heap quota");
        var reader=new PacketReader(payload);
        var budget=new ReadBudget(reader,limits);
        budget.heap=heapQuota;
        Tag value=readPayload(budget,reader.u8(),0);
        budget.checkBytes(0);reader.finish();
        return value;
    }

    public static Named readNamed(byte[] payload, Limits limits) throws IOException {
        var reader = new PacketReader(payload);
        Named result = readNamedPrefix(reader,limits);
        reader.finish();
        return result;
    }

    /** Detached NbtIo-style read: bound this root without requiring EOF after it. */
    public static Named readNamedPrefix(PacketReader reader, Limits limits) throws IOException {
        return readNamedPrefix(reader,limits,Long.MAX_VALUE);
    }

    /** A detached named root with an additional allocation quota, without requiring stream EOF. */
    public static Named readNamedPrefix(PacketReader reader,Limits limits,long heapQuota)throws IOException {
        return readNamedRoot(reader,limits,heapQuota);
    }

    /**
     * Native storage/world.calx read_gzipped (#596), like NbtIo.readCompressed:
     * read exactly the named root and stop. The unread gzip tail or trailer is
     * not part of NBT. The root is still strictly bounded and decoded once.
     * Owns and closes the supplied source.
     */
    public static Named readCompressedNamed(InputStream source,Limits limits)throws IOException{
        try(source;var gzip=new GZIPInputStream(source);
            var buffered=new BufferedInputStream(gzip,Math.min(limits.bytes(),8192))){
            return readNamedRoot(new StoredInput(buffered,limits.bytes()),limits,Long.MAX_VALUE);
        }
    }

    private static Named readNamedRoot(ReadInput reader,Limits limits,long heapQuota)throws IOException{
        if(heapQuota<0)throw new IllegalArgumentException("negative NBT heap quota");
        var budget=new ReadBudget(reader,limits);budget.heap=heapQuota;
        int type = reader.u8();
        String name = type == 0 ? "" : budget.utf();
        Tag tag = readPayload(budget, type, 0);
        budget.checkBytes(0);
        return new Named(name, tag);
    }

    private static Tag readPayload(ReadBudget b, int type, int depth) throws IOException {
        b.tag(depth);
        if(b.heap!=Long.MAX_VALUE)b.account(switch(type){
            case 0->0;case 1->9;case 2->10;case 3,5->12;case 4,6->16;
            case 7,11,12->24;case 8,9->36;case 10->48;default->0;
        });
        ReadInput r = b.reader;
        return switch (type) {
            case 0 -> End.INSTANCE;
            case 1 -> new ByteTag((byte) r.u8());
            case 2 -> new ShortTag(r.i16());
            case 3 -> new IntTag(r.i32());
            case 4 -> new LongTag(r.i64());
            case 5 -> new FloatTag(r.f32());
            case 6 -> new DoubleTag(r.f64());
            case 7 -> {int n=b.count(1);if(b.heap!=Long.MAX_VALUE)b.account(n);yield new ByteArrayTag(r.bytes(n));}
            case 8 -> {String s=b.utf();if(b.heap!=Long.MAX_VALUE)b.account(2L*s.length());yield new StringTag(s);}
            case 9 -> {
                int element = r.u8();
                int count = b.count(0);
                if(b.heap!=Long.MAX_VALUE)b.account(4L*count);
                if (element > 12 || (element == 0 && count != 0) || count > b.limits.tags() - b.tags) {
                    throw new ProtocolException("invalid NBT list type or count");
                }
                var list = new ArrayList<Tag>(Math.min(count, 1024));
                for (int i = 0; i < count; i++) list.add(readPayload(b, element, depth + 1));
                yield new ListTag(element, list);
            }
            case 10 -> {
                var children = new LinkedHashMap<String, Tag>();
                int next;
                int entries = 0;
                while ((next = r.u8()) != 0) {
                    if (++entries > b.limits.collectionLength()) throw new ProtocolException("too many NBT compound entries");
                    String name = b.utf();
                    if(b.heap!=Long.MAX_VALUE)b.account(28+2L*name.length()+(children.containsKey(name)?0:36));
                    children.put(name, readPayload(b, next, depth + 1));
                }
                yield new CompoundTag(children);
            }
            case 11 -> {
                int n=b.count(4);if(b.heap!=Long.MAX_VALUE)b.account(4L*n);
                int[] data = new int[n];
                for (int i = 0; i < data.length; i++) data[i] = r.i32();
                yield new IntArrayTag(data);
            }
            case 12 -> {
                int n=b.count(8);if(b.heap!=Long.MAX_VALUE)b.account(8L*n);
                long[] data = new long[n];
                for (int i = 0; i < data.length; i++) data[i] = r.i64();
                yield new LongArrayTag(data);
            }
            default -> throw new ProtocolException("unknown NBT type " + type);
        };
    }

    public static byte[] writeNetwork(Tag tag) throws IOException {
        return write(new Named("", tag), false);
    }

    public static byte[] writeNamed(Named named) throws IOException {
        return write(named, true);
    }

    /** An immutable payload made by this writer, never by accepting caller-supplied bytes.
     * Only shallow string/compound palette entries are supported. */
    public static final class PalettePayload {
        private final Tag tag;
        private final byte[] bytes;
        private final int relativeDepth;
        private PalettePayload(Tag tag,byte[] bytes,int relativeDepth) {
            this.tag=tag;this.bytes=bytes;this.relativeDepth=relativeDepth;
        }
        public Tag tag(){return tag;}
    }
    public static PalettePayload cachePalettePayload(Tag tag)throws IOException {
        int depth=paletteDepth(tag,0);
        var bytes=new ByteArrayOutputStream(128);
        try(var w=new DataOutputStream(bytes)){writePayload(tag,w,0,null,false);}
        return new PalettePayload(tag,bytes.toByteArray(),depth);
    }
    private static int paletteDepth(Tag tag,int depth)throws IOException {
        if(tag instanceof StringTag)return depth;
        if(depth>=2||!(tag instanceof CompoundTag compound))
            throw new IOException("not a shallow palette entry");
        int max=depth;
        for(Tag child:compound.children().values())max=Math.max(max,paletteDepth(child,depth+1));
        return max;
    }
    /** A chunk-only caller can supply previously encoded immutable palette entries.
     * Identity and the original write depth guard are checked before using a payload.
     * A miss, including an equal but independently read NBT tag, takes the normal writer. */
    public static byte[] writeNamedWithPaletteCache(Named named,java.util.function.Function<Tag,PalettePayload> lookup)throws IOException {
        return write(named,true,Objects.requireNonNull(lookup),true);
    }
    /** Same cached named writer without the contiguous primitive array owner,
     * for the paired test and benchmark. Network and ordinary named writes
     * always use the scalar path. */
    static byte[] writeNamedWithPaletteCacheScalar(Named named,java.util.function.Function<Tag,PalettePayload> lookup)throws IOException {
        return write(named,true,Objects.requireNonNull(lookup),false);
    }
    private static byte[] write(Named named, boolean name) throws IOException {return write(named,name,null,false);}
    private static byte[] write(Named named, boolean name, java.util.function.Function<Tag,PalettePayload> lookup,boolean packedArrays) throws IOException {
        ByteArrayOutputStream bytes=packedArrays?new PackedStorageBytes():new ByteArrayOutputStream();
        try (var w=bytes instanceof PackedStorageBytes packed?new PackedStorageWriter(packed):new DataOutputStream(bytes)) {
            w.writeByte(named.tag().type());
            if (name && named.tag().type() != 0) w.writeUTF(named.name());
            writePayload(named.tag(), w, 0,lookup,false);
        }
        return bytes.toByteArray();
    }

    /** Native nbt.tag.put_ints/put_longs, D258: reserve a complete
     * contiguous span, then store big-endian elements directly into the
     * private named-save output. Java plain byte array view stores also
     * support unaligned offsets; no native pointers or borrowed storage. */
    private static final class PackedStorageBytes extends ByteArrayOutputStream {
        private static final VarHandle INT_BE=MethodHandles.byteArrayViewVarHandle(int[].class,ByteOrder.BIG_ENDIAN);
        private static final VarHandle LONG_BE=MethodHandles.byteArrayViewVarHandle(long[].class,ByteOrder.BIG_ENDIAN);
        private int reserve(int length,int width){
            long end=(long)count+(long)length*width;
            if(end>Integer.MAX_VALUE)throw new OutOfMemoryError("Required array size too large");
            int need=(int)end;
            if(need>buf.length){
                // Scalar 4/8-byte writes would repeatedly double the existing
                // capacity. Choose that same final capacity in one allocation,
                // even when this span crosses several old growth boundaries.
                long multiple=Long.highestOneBit((end-1L)/buf.length)<<1;
                long growth=Math.min((long)Integer.MAX_VALUE-8,(long)buf.length*multiple);
                buf=Arrays.copyOf(buf,(int)Math.max(end,growth));
            }
            return need;
        }
        void ints(int[] values){
            int end=reserve(values.length,4),at=count;
            for(int value:values){INT_BE.set(buf,at,value);at+=4;}
            count=end;
        }
        void longs(long[] values){
            int end=reserve(values.length,8),at=count;
            for(long value:values){LONG_BE.set(buf,at,value);at+=8;}
            count=end;
        }
    }
    /** Only one writer owns its buffer. Keep DataOutputStream's byte count
     * in step with the direct spans, including integer saturation. */
    private static final class PackedStorageWriter extends DataOutputStream {
        private final PackedStorageBytes data;
        PackedStorageWriter(PackedStorageBytes data){super(data);this.data=data;}
        private void account(long bytes){written=(int)Math.min(Integer.MAX_VALUE,(long)written+bytes);}
        void ints(int[] values){data.ints(values);account((long)values.length*4);}
        void longs(long[] values){data.longs(values);account((long)values.length*8);}
    }

    private static void writePayload(Tag tag, DataOutputStream w, int depth,java.util.function.Function<Tag,PalettePayload> lookup,boolean palette) throws IOException {
        if (depth > DEFAULT_LIMITS.depth()) throw new ProtocolException("NBT depth budget exceeded");
        switch (tag) {
            case End ignored -> {}
            case ByteTag e -> w.writeByte(e.value());
            case ShortTag e -> w.writeShort(e.value());
            case IntTag e -> w.writeInt(e.value());
            case LongTag e -> w.writeLong(e.value());
            case FloatTag e -> w.writeInt(Float.floatToRawIntBits(e.value()));
            case DoubleTag e -> w.writeLong(Double.doubleToRawLongBits(e.value()));
            case ByteArrayTag e -> {
                w.writeInt(e.value.length);
                w.write(e.value);
            }
            case StringTag e -> w.writeUTF(e.value());
            case ListTag e -> {
                w.writeByte(e.elementType());
                w.writeInt(e.elements().size());
                for (Tag child : e.elements()) {
                    PalettePayload cached=palette&&lookup!=null&&(child instanceof StringTag||child instanceof CompoundTag)?lookup.apply(child):null;
                    if(cached!=null&&cached.tag==child&&depth+1+cached.relativeDepth<=DEFAULT_LIMITS.depth())w.write(cached.bytes);
                    else writePayload(child,w,depth+1,lookup,false);
                }
            }
            case CompoundTag e -> {
                for (var child : e.children().entrySet()) {
                    w.writeByte(child.getValue().type());
                    w.writeUTF(child.getKey());
                    writePayload(child.getValue(),w,depth+1,lookup,lookup!=null&&child.getKey().equals("palette"));
                }
                w.writeByte(0);
            }
            case IntArrayTag e -> {
                w.writeInt(e.value.length);
                if(w instanceof PackedStorageWriter packed)packed.ints(e.value);
                else for (int value : e.value) w.writeInt(value);
            }
            case LongArrayTag e -> {
                w.writeInt(e.value.length);
                if(w instanceof PackedStorageWriter packed)packed.longs(e.value);
                else for (long value : e.value) w.writeLong(value);
            }
        }
    }
}
