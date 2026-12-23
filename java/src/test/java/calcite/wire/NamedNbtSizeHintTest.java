package calcite.wire;

import calcite.wire.NbtCodec.*;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.*;

/** A capacity hint never changes the exact encoded bytes of ordinary named storage roots. */
public final class NamedNbtSizeHintTest {
    public static void main(String[] args) throws Exception {
        var random = new SplittableRandom(6081);
        var all = new LinkedHashMap<String,Tag>();
        all.put("byte",new ByteTag((byte)-128));
        all.put("short",new ShortTag((short)-32768));
        all.put("int",new IntTag(Integer.MIN_VALUE));
        all.put("long",new LongTag(Long.MAX_VALUE));
        all.put("negative zero",new FloatTag(-0.0f));
        all.put("float bits",new FloatTag(Float.intBitsToFloat(0x7fa12345)));
        all.put("double bits",new DoubleTag(Double.longBitsToDouble(0x7ff123456789abcdL)));
        all.put("double negative zero",new DoubleTag(-0.0));
        all.put("utf\0😀",new StringTag("minecraft:example\0漢字😀"));
        all.put("list",new ListTag(10,List.of(
                new CompoundTag(Map.of("a",new IntTag(1))),
                new CompoundTag(Map.of("b",new StringTag("two"))))));
        all.put("empty list",new ListTag(0,List.of()));
        all.put("empty compound",new CompoundTag(Map.of()));
        var ints = new int[8193];
        var longs = new long[8193];
        for (int i=0;i<ints.length;i++) { ints[i]=random.nextInt(); longs[i]=random.nextLong(); }
        all.put("ints",new IntArrayTag(ints));
        all.put("longs",new LongArrayTag(longs));
        all.put("bytes",new ByteArrayTag(bytes(random,35_000)));
        check(new Named("world root\0😀",new CompoundTag(all)));
        check(new Named("",End.INSTANCE));
        check(new Named("scalar",new ByteTag((byte)127)));
        check(new Named("large string",new StringTag("aé😀".repeat(3000))));
        // Valid array sizes around common output capacities. Include roots larger
        // than the bounded initial estimate, and roots that greatly shrink.
        for (int size:new int[]{0,1,119,120,121,127,128,129,511,512,513,639,640,641,
                2047,2048,2049,2687,2688,2689,8191,8192,8193,10_879,10_880,10_881,
                16_383,16_384,16_385,35_000,65_537,1_048_576}) {
            check(new Named("b",new ByteArrayTag(bytes(random,size))));
            var fields=new LinkedHashMap<String,Tag>();
            fields.put("prefix",new StringTag("offset"));
            fields.put("data",new ByteArrayTag(bytes(random,size)));
            fields.put("suffix",new LongTag(0x0102030405060708L));
            check(new Named("",new CompoundTag(fields)));
        }
        documentEdits(random);
        System.out.println("NamedNbtSizeHintTest: exact independent ordered storage bytes for different bounded estimates");
    }

    private static void documentEdits(SplittableRandom random)throws IOException {
        var source=calcite.world.ChunkNbtDocument.createFull(new calcite.world.ChunkPos(12,-7),-4);
        var fields=new LinkedHashMap<String,Tag>(source.tag().children());
        fields.put("ordinary preserved field",new ByteArrayTag(bytes(random,1_048_576)));
        var large=source.withTag(new CompoundTag(fields));
        byte[] initial=large.bytes();
        if(!Arrays.equals(initial,reference(new Named("",large.tag()))))throw new AssertionError("large root");
        var loaded=calcite.world.ChunkNbtDocument.read(initial);
        fields=new LinkedHashMap<>(loaded.tag().children());
        fields.put("ordinary preserved field",new ByteArrayTag(bytes(random,6)));
        var shrunk=loaded.withTag(new CompoundTag(fields));
        byte[] small=shrunk.bytes();
        if(!Arrays.equals(small,reference(new Named("",shrunk.tag()))))throw new AssertionError("shrunk root");
        fields.put("ordinary preserved field",new ByteArrayTag(bytes(random,35_000)));
        var grown=shrunk.withTag(new CompoundTag(fields));
        byte[] current=grown.bytes();
        if(!Arrays.equals(current,reference(new Named("",grown.tag()))))throw new AssertionError("grown root");
        current[0]^=0x55;
        if(!Arrays.equals(grown.bytes(),reference(new Named("",grown.tag()))))throw new AssertionError("document output alias");
    }

    private static byte[] bytes(SplittableRandom random,int size) {
        var bytes=new byte[size];
        random.nextBytes(bytes);
        return bytes;
    }

    private static void check(Named named)throws IOException {
        byte[] expected=reference(named);
        byte[] actual=NbtCodec.writeNamed(named);
        if(!Arrays.equals(expected,actual))throw new AssertionError("named output mismatch: "+named.name());
        for(int estimate:new int[]{0,32,Math.max(1,expected.length/2),expected.length,expected.length+1024,65_536,1_048_576}){
            if(!Arrays.equals(expected,NbtCodec.writeNamed(named,estimate)))
                throw new AssertionError("initial capacity changed bytes: "+estimate);
        }
        var read=NbtCodec.readNamed(actual,NbtCodec.DEFAULT_LIMITS);
        if(!Arrays.equals(expected,NbtCodec.writeNamed(read)))throw new AssertionError("named round trip changed bytes");
        // Returned output is caller-owned, not retained by the encoder or root.
        actual[0]^=0x55;
        if(!Arrays.equals(expected,NbtCodec.writeNamed(named)))throw new AssertionError("output alias");
    }

    private static byte[] reference(Named named)throws IOException {
        var bytes=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(bytes)){
            out.writeByte(named.tag().type());
            if(named.tag().type()!=0)out.writeUTF(named.name());
            payload(out,named.tag());
        }
        return bytes.toByteArray();
    }

    private static void payload(DataOutputStream out,Tag tag)throws IOException {
        switch(tag){
            case End ignored -> {}
            case ByteTag v -> out.writeByte(v.value());
            case ShortTag v -> out.writeShort(v.value());
            case IntTag v -> out.writeInt(v.value());
            case LongTag v -> out.writeLong(v.value());
            case FloatTag v -> out.writeInt(Float.floatToRawIntBits(v.value()));
            case DoubleTag v -> out.writeLong(Double.doubleToRawLongBits(v.value()));
            case StringTag v -> out.writeUTF(v.value());
            case ByteArrayTag v -> {var data=v.value();out.writeInt(data.length);out.write(data);}
            case IntArrayTag v -> {var data=v.value();out.writeInt(data.length);for(int n:data)out.writeInt(n);}
            case LongArrayTag v -> {var data=v.value();out.writeInt(data.length);for(long n:data)out.writeLong(n);}
            case ListTag v -> {out.writeByte(v.elementType());out.writeInt(v.elements().size());for(var child:v.elements())payload(out,child);}
            case CompoundTag v -> {
                for(var child:v.children().entrySet()){
                    out.writeByte(child.getValue().type());out.writeUTF(child.getKey());payload(out,child.getValue());
                }
                out.writeByte(0);
            }
        }
    }
}
