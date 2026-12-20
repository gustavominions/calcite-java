package calcite.wire;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Detached stock data. This codec never places blocks, loads entities or interprets keys. */
public record StockItemMetadata(CompoundTag saved) implements ScalarItemStacks.Value {
    public static final int CHILDREN=128, UNITS=256;
    private static final Limits WIRE=new Limits(10,512,16<<10,CHILDREN);
    private static final int PROPERTIES=32;

    public StockItemMetadata {
        if (!bounded(saved,0,new int[1])) throw new IllegalArgumentException("stock item metadata outside bounds");
    }

    static StockItemMetadata read(PacketReader r)throws ProtocolException {
        return read(r,false);
    }

    static StockItemMetadata read(PacketReader r,boolean detachedCustomData)throws ProtocolException {
        Tag tag;
        try {
            tag=NbtCodec.readNetwork(r,WIRE);
            if(tag instanceof End)throw StockItemWireDiagnostic.failure("io.netty.handler.codec.DecoderException: Expected non-null compound tag");
            if (tag instanceof CompoundTag compound) return new StockItemMetadata(compound);
        } catch (ProtocolException invalid) {
            if(StockItemWireDiagnostic.message(invalid)!=null)throw invalid;
            throw StockItemWireDiagnostic.nbtFailure(invalid);
        } catch (IOException | IllegalArgumentException unsupported) {
            throw new ProtocolException("stock item metadata outside bounds");
        }
        if (detachedCustomData && bounded(tag,0,new int[1]))
            throw StockItemWireDiagnostic.rejectedCustomData(tag);
        throw new ProtocolException("stock item metadata must be a compound");
    }
    void write(PacketWriter w)throws ProtocolException {
        try { w.raw(NbtCodec.writeNetwork(saved)); }
        catch (IOException unsupported) { throw new ProtocolException("cannot encode stock item metadata"); }
    }

    private static boolean bounded(Tag value,int depth,int[] nodes) {
        if (value==null||depth>8||++nodes[0]>384) return false;
        return switch(value) {
            case CompoundTag c -> c.children().size()<=CHILDREN && c.children().entrySet().stream()
                    .allMatch(e->word(e.getKey())&&bounded(e.getValue(),depth+1,nodes));
            case ListTag list -> list.elements().size()<=CHILDREN && list.elements().stream()
                    .allMatch(t->bounded(t,depth+1,nodes));
            case StringTag text -> word(text.value());
            case ByteArrayTag n -> n.value().length<=CHILDREN;
            case IntArrayTag n -> n.value().length<=CHILDREN;
            case LongArrayTag n -> n.value().length<=CHILDREN;
            case FloatTag n -> Float.isFinite(n.value());
            case DoubleTag n -> Double.isFinite(n.value());
            case End ignored -> false;
            default -> true;
        };
    }

    private static boolean word(String value) { return value.length()<=UNITS&&value.indexOf('\0')<0; }

    public record Properties(Map<String,String> values) implements ScalarItemStacks.Value {
        public Properties {
            if (values.size()>PROPERTIES||values.entrySet().stream().anyMatch(e->!word(e.getKey())||!word(e.getValue())))
                throw new IllegalArgumentException("stock item block properties outside bounds");
            values=Collections.unmodifiableMap(new LinkedHashMap<>(values));
        }

        public CompoundTag saved() {
            var fields=new HashMap<String,Tag>();
            values.forEach((key,value)->fields.put(key,new StringTag(value)));
            return new CompoundTag(fields);
        }

        static Properties read(PacketReader r)throws ProtocolException {
            int n=r.count(PROPERTIES);
            var fields=new LinkedHashMap<String,String>();
            for (int i=0;i<n;i++) fields.put(r.string(UNITS),r.string(UNITS));
            try { return new Properties(openOrder(fields,n)); }
            catch (IllegalArgumentException bad) { throw new ProtocolException("stock item block properties outside bounds"); }
        }

        void write(PacketWriter w) {
            w.varInt(values.size());
            values.forEach((key,value)->w.string(key,UNITS).string(value,UNITS));
        }

        private static Map<String,String> openOrder(Map<String,String> values,int expected) {
            int size=2;
            while (size<(expected*4+2)/3) size*=2;
            var positions=new String[size];
            for (String key:values.keySet()) {
                int hash=key.hashCode()*0x9e3779b9;
                int at=(hash^(hash>>>16))&(size-1);
                while (positions[at]!=null) at=(at+1)&(size-1);
                positions[at]=key;
            }
            var ordered=new LinkedHashMap<String,String>();
            for (int i=positions.length-1;i>=0;i--) if (positions[i]!=null)
                ordered.put(positions[i],values.get(positions[i]));
            return ordered;
        }
    }
}
