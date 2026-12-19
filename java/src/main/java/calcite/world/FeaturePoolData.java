package calcite.world;

import calcite.wire.NbtCodec.*;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Inline placed features in saved jigsaw pool elements. */
final class FeaturePoolData {
    private FeaturePoolData() {}

    static Tag encode(Object value) {
        if(value instanceof String s)return new StringTag(s);
        if(value instanceof Boolean b)return new ByteTag((byte)(b?1:0));
        if(value instanceof BigDecimal n)return new DoubleTag(n.doubleValue());
        if(value instanceof Double n)return new DoubleTag(n);
        if(value instanceof Float n)return new FloatTag(n);
        if(value instanceof Number n) {
            long v=n.longValue();
            return v>=Integer.MIN_VALUE&&v<=Integer.MAX_VALUE?new IntTag((int)v):new LongTag(v);
        }
        if(value instanceof Map<?,?> m) {
            var out=new LinkedHashMap<String,Tag>();
            for(var e:m.entrySet())out.put(SurfaceAssets.text(e.getKey()),encode(e.getValue()));
            return new CompoundTag(out);
        }
        if(value instanceof List<?> list) {
            var out=new ArrayList<Tag>();
            for(var v:list)out.add(encode(v));
            int type=out.isEmpty()?0:out.getFirst().type();
            return new ListTag(type,out);
        }
        throw new IllegalArgumentException("invalid inline feature value");
    }

    static Object decode(Tag value) {
        if(value instanceof StringTag s)return s.value();
        if(value instanceof ByteTag n)return n.value()!=0;
        if(value instanceof ShortTag n)return n.value();
        if(value instanceof IntTag n)return n.value();
        if(value instanceof LongTag n)return n.value();
        if(value instanceof FloatTag n)return n.value();
        if(value instanceof DoubleTag n)return n.value();
        if(value instanceof CompoundTag c) {
            var out=new LinkedHashMap<String,Object>();
            c.children().forEach((k,v)->out.put(k,decode(v)));
            return out;
        }
        if(value instanceof ListTag list)return list.elements().stream().map(FeaturePoolData::decode).toList();
        throw new IllegalArgumentException("invalid inline feature tag");
    }
}
