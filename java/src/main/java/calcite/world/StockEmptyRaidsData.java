package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.HashMap;
import java.util.Set;

/** Native Raids.fresh/load/tick/pack, only the canonical empty map.
 * No registration, raid creation, raider lookup or spawn authority. */
final class StockEmptyRaidsData {
    record Saved(int nextId,int ticks){
        CompoundTag pack(){
            var fields=new HashMap<String,Tag>();
            fields.put("next_id",new IntTag(nextId));fields.put("tick",new IntTag(ticks));
            return new CompoundTag(fields);
        }
    }
    static Saved canonical(WorldTimeFiles.Image source)throws IOException{
        if(source.bytes()==null)return new Saved(1,0);
        var named=WorldTimeFiles.document(source);
        if(!named.name().isEmpty()||!(named.tag() instanceof CompoundTag root)
                ||!root.children().keySet().equals(Set.of("DataVersion","data"))
                ||!new IntTag(MinecraftProtocol.DATA_VERSION).equals(root.children().get("DataVersion"))
                ||!(root.children().get("data") instanceof CompoundTag data)
                ||!data.children().keySet().equals(Set.of("next_id","tick"))
                ||!(data.children().get("next_id") instanceof IntTag next)
                ||!(data.children().get("tick") instanceof IntTag ticks))
            throw new IOException("unsupported ordinary empty raids saved envelope");
        return new Saved(next.value(),ticks.value());
    }
    static String key(String dimension)throws IOException{
        String path=switch(dimension){
            case "minecraft:overworld" -> "overworld";
            case "minecraft:the_nether" -> "the_nether";
            case "minecraft:the_end" -> "the_end";
            default -> throw new IOException("unsupported ordinary empty raids dimension");
        };
        return "dimensions/minecraft/"+path+"/data/minecraft/raids.dat";
    }
    private final int nextId;
    private int ticks;
    private boolean dirty;
    private long dirtyEpoch;
    StockEmptyRaidsData(Saved state,boolean fresh){
        nextId=state.nextId;ticks=state.ticks;dirty=fresh;
    }
    // Native Raids.tick uses wrapping_add, and marks even an empty raid
    // map every 200 actual running dimension turns (not global time).
    void tick(boolean runs){
        if(runs&&++ticks%200==0){dirty=true;dirtyEpoch++;}
    }
    boolean dirty(){return dirty;}
    CompoundTag pack(){return new Saved(nextId,ticks).pack();}
    long dirtyEpoch(){return dirtyEpoch;}
    void checkpointed(long captured){if(dirtyEpoch==captured)dirty=false;}
}
