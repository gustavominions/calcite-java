package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.*;

/** Only already-held canonical occupied hive rows, before release is due.
 * No release, live occupant, flower, weather, interaction or inventory owner. */
final class LiveStockHiveTimers {
    private static final StringTag ID=new StringTag("minecraft:beehive");
    private static final CompoundTag BEE=new CompoundTag(Map.of("id",new StringTag("minecraft:bee")));
    private static final Set<String> ROW_FIELDS=Set.of("id","x","y","z","keepPacked","bees");
    private static final Set<String> OCCUPANT_FIELDS=Set.of("entity_data","ticks_in_hive","min_ticks_in_hive");
    private static final VanillaWorldRegistries REGISTRY=VanillaWorldRegistries.v26_4_1();
    private static final int NEST_TYPE=REGISTRY.blockType(REGISTRY.blockStates().decode(new StringTag("minecraft:bee_nest")));
    private static final int HIVE_TYPE=REGISTRY.blockType(REGISTRY.blockStates().decode(new StringTag("minecraft:beehive")));
    private final LivePlayWorld world;
    private final TicketedStockLevel level;
    private final StockLevelRandom random;
    private final LiveBlockPublications output;
    private final String dimension;

    LiveStockHiveTimers(LivePlayWorld world,TicketedStockLevel level,StockLevelRandom random,LiveBlockPublications output,String dimension){
        this.world=Objects.requireNonNull(world);this.level=Objects.requireNonNull(level);this.random=Objects.requireNonNull(random);
        this.output=Objects.requireNonNull(output);this.dimension=Objects.requireNonNull(dimension);
    }
    static boolean isHive(int state){
        if(state<0||state>=REGISTRY.blockStates().size())return false;
        int kind=REGISTRY.blockType(state);return kind==NEST_TYPE||kind==HIVE_TYPE;
    }
    static boolean at(BlockPos p,CompoundTag row){
        var f=row.children();return new IntTag(p.x()).equals(f.get("x"))&&new IntTag(p.y()).equals(f.get("y"))&&new IntTag(p.z()).equals(f.get("z"));
    }
    // Calx Level.each_bee_stays + tick_bees_inside, known canonical tree-saved occupants only.
    // Strictly greater than minimum is the release branch; equality still increments once.
    static CompoundTag advance(BlockPos p,CompoundTag row){
        var f=row.children();
        if(!ID.equals(f.get("id"))||!at(p,row)||!ROW_FIELDS.containsAll(f.keySet())||
                f.get("keepPacked")!=null&&!new ByteTag((byte)0).equals(f.get("keepPacked"))||
                !(f.get("bees") instanceof ListTag bees)||bees.elementType()!=10||bees.elements().isEmpty()||bees.elements().size()>3)return null;
        var next=new ArrayList<Tag>(bees.elements().size());
        for(var value:bees.elements()){
            if(!(value instanceof CompoundTag occupant))return null;var data=occupant.children();
            if(!data.keySet().equals(OCCUPANT_FIELDS)||!BEE.equals(data.get("entity_data"))||
                    !new IntTag(600).equals(data.get("min_ticks_in_hive"))||!(data.get("ticks_in_hive") instanceof IntTag ticks)||
                    ticks.value()<0||ticks.value()>600)return null;
            var n=new LinkedHashMap<>(data);n.put("ticks_in_hive",new IntTag(ticks.value()+1));next.add(new CompoundTag(n));
        }
        var changed=new LinkedHashMap<>(f);changed.put("bees",new ListTag(10,next));return new CompoundTag(changed);
    }
    boolean tickRow(BlockPos.ChunkPos column,CompoundTag row)throws IOException{
        var f=row.children();if(!ID.equals(f.get("id")))return false;
        if(!(f.get("x") instanceof IntTag x)||!(f.get("y") instanceof IntTag y)||!(f.get("z") instanceof IntTag z))return true;
        var p=new BlockPos(x.value(),y.value(),z.value());if(!p.chunk().equals(column))return true;
        if(level.hasRegisteredPlayers()||!world.stablePassiveSupport()||!isHive(world.state(p).orElse(-1)))return true;
        if(!level.deferStockHiveTurn(p,row))return true;
        // Native hive_buzzes: the level RNG trial is separate from the sound seed.
        if(random.nextDouble()<.005)output.stockHiveBuzz(dimension,p);
        return true;
    }
}
