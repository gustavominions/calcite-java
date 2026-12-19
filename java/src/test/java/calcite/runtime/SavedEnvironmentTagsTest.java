package calcite.runtime;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.DoubleTag;
import calcite.wire.NbtCodec.FloatTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ShortTag;
import calcite.wire.NbtCodec.Tag;

import java.util.Map;

public final class SavedEnvironmentTagsTest {
    public static void main(String[] args)throws Exception{
        check(Map.of(),-20,0);
        check(Map.of("fall_distance",new DoubleTag(3.75)), -20,3.75);
        check(Map.of("Fire",new ShortTag((short)8)),8,0);
        check(Map.of("FallDistance",new FloatTag(2.5f)),-20,2.5);
        check(Map.of("Fire",new ShortTag((short)5),"FallDistance",new FloatTag(2.5f),
                "fall_distance",new DoubleTag(0)),5,0);
        refused(Map.of("fall_distance",new DoubleTag(Double.NaN)));
        refused(Map.of("Fire",new IntTag(32768)));
        System.out.println("Saved environment tags: absence, legacy fallback, modern precedence and range checks");
    }

    private static void check(Map<String,Tag> data,int fire,double fall)throws Exception{
        var snapshot=new StockPlayVitals(new CompoundTag(data)).snapshot();
        equal(snapshot.children().get("Fire"),new ShortTag((short)fire));
        equal(snapshot.children().get("fall_distance"),new DoubleTag(fall));
    }
    private static void refused(Map<String,Tag> data)throws Exception{
        try{
            new StockPlayVitals(new CompoundTag(data));
            throw new AssertionError("invalid environment tag allowed");
        }catch(IllegalArgumentException expected){}
    }
    private static void equal(Object actual,Object wanted){
        if(!wanted.equals(actual))throw new AssertionError(actual+" != "+wanted);
    }
}
