package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.HashMap;
import java.util.Set;

/** Native TraderData and the complete empty-player branch of the ordinary
 * Overworld wandering-trader minute owner. No spawn, selection of a player
 * or borrowing of the level's random stream is represented here. */
final class StockWanderingTraderData {
    private static final int DAY=24000,MINUTE=1200,CHANCE=25;
    record Saved(int delay,int chance){
        CompoundTag pack(){
            var fields=new HashMap<String,Tag>();
            if(delay!=DAY)fields.put("spawn_delay",new IntTag(delay));
            if(chance!=CHANCE)fields.put("spawn_chance",new IntTag(chance));
            return new CompoundTag(fields);
        }
    }
    static Saved canonical(WorldTimeFiles.Image source)throws IOException{
        if(source.bytes()==null)return new Saved(DAY,CHANCE);
        var doc=WorldTimeFiles.document(source);
        if(!doc.name().isEmpty()||!(doc.tag() instanceof CompoundTag root)
                ||!root.children().keySet().equals(Set.of("DataVersion","data"))
                ||!new IntTag(MinecraftProtocol.DATA_VERSION).equals(root.children().get("DataVersion"))
                ||!(root.children().get("data") instanceof CompoundTag data))
            throw new IOException("unsupported ordinary wandering trader saved envelope");
        return canonical(data);
    }
    private static Saved canonical(CompoundTag data)throws IOException{
        var delay=data.children().getOrDefault("spawn_delay",new IntTag(DAY));
        var chance=data.children().getOrDefault("spawn_chance",new IntTag(CHANCE));
        // Only canonical current states reachable from the native minute
        // owner. Never normalize unknown, migrated or malformed inputs.
        if(!(delay instanceof IntTag d)||d.value()<MINUTE||d.value()>DAY||d.value()%MINUTE!=0
                ||!(chance instanceof IntTag c)||c.value()<CHANCE||c.value()>75||c.value()%CHANCE!=0)
            throw new IOException("unsupported ordinary wandering trader saved values");
        var saved=new Saved(d.value(),c.value());
        if(!saved.pack().equals(data))throw new IOException("noncanonical ordinary wandering trader saved fields");
        return saved;
    }

    private int delay,chance,until=MINUTE;
    private final WorldgenRandom.Legacy ownRandom;
    private boolean dirty;
    private long dirtyEpoch;
    StockWanderingTraderData(Saved source,long seed){
        delay=source.delay;chance=source.chance;ownRandom=new WorldgenRandom.Legacy(seed);
    }
    void tickEmpty(boolean normal,boolean spawnMobs,boolean spawnTraders){
        if(!normal||!spawnMobs||!spawnTraders)return;
        if(--until>0)return;
        until=MINUTE;
        delay-=MINUTE;dirty=true;dirtyEpoch++;
        if(delay>0)return;
        delay=DAY;
        int before=chance;
        chance=Math.max(CHANCE,Math.min(75,before+CHANCE));
        // Native wandering_trader: the private LegacyRandom is drawn
        // before pick_player. No living player means success without
        // emergence, resets chance and draws no level random or next(10).
        if(ownRandom.nextInt(100)<=before)chance=CHANCE;
    }
    boolean dirty(){return dirty;}
    CompoundTag pack(){return new Saved(delay,chance).pack();}
    long dirtyEpoch(){return dirtyEpoch;}
    void checkpointed(long captured){if(dirtyEpoch==captured)dirty=false;}
}
