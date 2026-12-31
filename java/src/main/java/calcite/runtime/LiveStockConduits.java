package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.LiveChunkEditor;
import calcite.world.StockFluidFacts;
import calcite.world.VanillaWorldRegistries;
import java.util.*;

/**
 * Native conduit_tick/conduit_ambient, already-held ordinary no-player,
 * nonhunting stock source. No saved Target, recipient search, effect,
 * damage, fluid/block write, visitor, or arbitrary registry admission.
 */
final class LiveStockConduits {
    private static final StringTag ID=new StringTag("minecraft:conduit");
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int KIND=R.blockTypeId("minecraft:conduit");
    private static final Set<String> FIELDS=Set.of("id","x","y","z","keepPacked","components");
    private static final int[] FRAME=frameOffsets();
    private static int[] frameOffsets(){
        // Native x, y, z loop order, retaining only the exact 42 reads.
        var result=new int[42*3];int n=0;
        for(int x=-2;x<=2;x++)for(int y=-2;y<=2;y++)for(int z=-2;z<=2;z++){
            int ax=Math.abs(x),ay=Math.abs(y),az=Math.abs(z);
            if((ax>1||ay>1||az>1)&&((x==0&&(ay==2||az==2))||(y==0&&(ax==2||az==2))||(z==0&&(ax==2||ay==2)))){
                result[n++]=x;result[n++]=y;result[n++]=z;
            }
        }
        if(n!=result.length)throw new AssertionError("native conduit frame size");
        return result;
    }
    record Cursor(boolean active,long nextAmbient){}
    private record Held(long residency,Cursor cursor){}
    private final LivePlayWorld world;
    private final TicketedStockLevel level;
    private final StockFluidFacts facts;
    private final StockLevelRandom random;
    private final LiveBlockPublications output;
    private final String dimension;
    private final Map<BlockPos,Held> states=new HashMap<>();
    private final Map<BlockPos,Long> declined=new HashMap<>();
    LiveStockConduits(LivePlayWorld world,TicketedStockLevel level,StockFluidFacts facts,StockLevelRandom random,
                      LiveBlockPublications output,String dimension){
        this.world=Objects.requireNonNull(world);this.level=Objects.requireNonNull(level);this.facts=Objects.requireNonNull(facts);
        this.random=Objects.requireNonNull(random);this.output=Objects.requireNonNull(output);this.dimension=Objects.requireNonNull(dimension);
    }
    static boolean conduitState(int state){return state>=0&&state<R.blockStates().size()&&R.blockType(state)==KIND;}
    static boolean valid(BlockPos p,CompoundTag row){
        var f=row.children();
        return ID.equals(f.get("id"))&&new IntTag(p.x()).equals(f.get("x"))&&new IntTag(p.y()).equals(f.get("y"))&&
                new IntTag(p.z()).equals(f.get("z"))&&FIELDS.containsAll(f.keySet())&&
                (f.get("keepPacked")==null||new ByteTag((byte)0).equals(f.get("keepPacked")))&&
                (f.get("components")==null||new CompoundTag(Map.of()).equals(f.get("components")));
    }
    Cursor cursor(BlockPos p){var h=states.get(p);return h==null?null:h.cursor();}
    void unload(BlockPos.ChunkPos col){states.keySet().removeIf(p->p.chunk().equals(col));declined.keySet().removeIf(p->p.chunk().equals(col));}
    void changed(LiveChunkEditor.Edit edit,int before){
        if(edit.block()==null)return;
        if(conduitState(before)!=conduitState(edit.block().stateId())){
            var p=BlockPos.unpack(edit.block().packedPosition());states.remove(p);declined.remove(p);
        }
    }
    private int heldState(int x,int y,int z){
        var c=new ChunkPos(x>>4,z>>4);
        if(!level.fullResident(c))return -1;
        var body=level.lighting().column(c).map(v->v.world()).orElse(null);
        return body==null||y<body.minY()||y>=body.maxYExclusive()?-1:body.block(x&15,y,z&15);
    }
    /** Unknown held input is distinct from a genuinely dry/incomplete frame.
     * Read order is the native 27 water cells then 42 plane offsets. */
    int frameCount(BlockPos p){
        for(int ox=-1;ox<=1;ox++)for(int oy=-1;oy<=1;oy++)for(int oz=-1;oz<=1;oz++){
            int state=heldState(p.x()+ox,p.y()+oy,p.z()+oz);
            if(state<0)return -1;
            if(!facts.stockConduitWater(state))return 0;
        }
        int count=0;
        for(int i=0;i<FRAME.length;i+=3){
            int state=heldState(p.x()+FRAME[i],p.y()+FRAME[i+1],p.z()+FRAME[i+2]);
            if(state<0)return -1;
            if(facts.stockConduitFrame(state))count++;
        }
        return count;
    }
    private void decline(BlockPos p,long residency){states.remove(p);declined.put(p,residency);}
    boolean tickRow(BlockPos.ChunkPos column,CompoundTag row){
        var f=row.children();if(!ID.equals(f.get("id")))return false;
        if(!(f.get("x") instanceof IntTag x)||!(f.get("y") instanceof IntTag y)||!(f.get("z") instanceof IntTag z))return true;
        var p=new BlockPos(x.value(),y.value(),z.value());if(!p.chunk().equals(column))return true;
        long residency=level.fullResidencyOrder(new ChunkPos(p.x()>>4,p.z()>>4));
        if(residency==0||Objects.equals(declined.get(p),residency))return true;
        if(!facts.stockConduitFactsReady()||!valid(p,row)||level.hasRegisteredPlayers()||!world.stablePassiveSupport()||
                !conduitState(world.state(p).orElse(-1))||!world.uniqueBlockEntity(p,row)){
            decline(p,residency);return true;
        }
        var old=states.get(p);
        boolean fresh=old==null||old.residency()!=residency;
        Cursor current=fresh?new Cursor(false,0):old.cursor();
        boolean active=current.active();long next=current.nextAmbient(),now=world.gameTime();
        boolean activate=false,deactivate=false;
        // A full hunting frame is never admitted, even at fresh intake.
        if(fresh||now%40==0){
            int count=frameCount(p);
            if(count<0||count>=42){decline(p,residency);return true;}
            if(now%40==0){boolean after=count>=16;activate=after&&!active;deactivate=active&&!after;active=after;}
        }
        // Native conduit_pulse reaches no players. With absent Target and
        // count<42, conduit_hunt(false) takes no target lookup or random
        // draw and keeps the row; proceed directly to conduit_ambient.
        if(activate)sound(p,"minecraft:block.conduit.activate");
        else if(deactivate)sound(p,"minecraft:block.conduit.deactivate");
        if(active){
            if(now%80==0)sound(p,"minecraft:block.conduit.ambient");
            if(now>next){next=now+60+random.nextInt(40);sound(p,"minecraft:block.conduit.ambient.short");}
        }
        states.put(p,new Held(residency,new Cursor(active,next)));
        return true;
    }
    private void sound(BlockPos p,String name){
        output.stockBlockSound(dimension,p,name,1F,1F,output.soundSeeds(dimension).getAsLong());
    }
}
