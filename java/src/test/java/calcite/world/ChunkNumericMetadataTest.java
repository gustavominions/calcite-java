package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.*;

/** NumericTag.longValue in native storage/chunk.calx, including fallback,
 * floor of negative fractions and saturating f64 conversion. */
public final class ChunkNumericMetadataTest {
    private record Row(Tag input,long expected){}
    public static void main(String[] args){
        var rows=List.of(new Row(null,0),new Row(new StringTag("9"),0),
                new Row(new ByteTag((byte)-2),-2),new Row(new ShortTag((short)-123),-123),
                new Row(new IntTag(Integer.MIN_VALUE),Integer.MIN_VALUE),new Row(new LongTag(Long.MIN_VALUE),Long.MIN_VALUE),
                new Row(new LongTag(Long.MAX_VALUE),Long.MAX_VALUE),new Row(new FloatTag(-1.25f),-2),
                new Row(new DoubleTag(-2.75),-3),new Row(new FloatTag(2.75f),2),new Row(new DoubleTag(-Double.MIN_VALUE),-1),
                new Row(new FloatTag(Float.NaN),0),new Row(new DoubleTag(Double.NaN),0),
                new Row(new DoubleTag(Double.POSITIVE_INFINITY),Long.MAX_VALUE),new Row(new FloatTag(Float.NEGATIVE_INFINITY),Long.MIN_VALUE),
                new Row(new DoubleTag(0x1.0p63),Long.MAX_VALUE),new Row(new DoubleTag(-0x1.0p63),Long.MIN_VALUE),
                new Row(new DoubleTag(Math.nextDown(0x1.0p63)),9223372036854774784L),
                new Row(new DoubleTag(-0.0),0));
        for(var row:rows){
            var base=ChunkNbtDocument.createFull(new ChunkPos(0,0),-4);
            var fields=new LinkedHashMap<>(base.tag().children());
            if(row.input==null)fields.remove("InhabitedTime");else fields.put("InhabitedTime",row.input);
            var doc=base.withTag(new CompoundTag(fields));
            assert doc.inhabitedTime()==row.expected:row;
            assert Objects.equals(doc.tag().children().get("InhabitedTime"),row.input); // original preserved
            var normalized=ChunkNbtSnapshot.normalize(doc.tag(),-4,24,message->{throw new AssertionError(message);});
            assert ((LongTag)normalized.children().get("InhabitedTime")).value()==row.expected:row;
        }
        System.out.println("chunk numeric metadata: 19 native floor/saturated/fallback vectors for original live and detached decoding");
    }
}
