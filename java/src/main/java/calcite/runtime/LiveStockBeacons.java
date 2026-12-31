package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.LightStates;
import calcite.world.LiveChunkEditor;
import calcite.world.StockFluidFacts;
import calcite.world.VanillaWorldRegistries;
import calcite.world.WorldChunk;
import java.io.IOException;
import java.util.*;

/** Native world/beacon.calx's already-held ordinary local beam/base
 * ticker. The level's complete absent roster is mandatory: no effects,
 * advancement, menu selection, guest, or player detection is introduced. */
final class LiveStockBeacons {
    private static final StringTag ID=new StringTag("minecraft:beacon");
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final LightStates LIGHT=LightStates.vanilla26_4_1();
    private static final int BEACON=R.blockStates().decode(ID),BEDROCK=R.blockStates().decode(new StringTag("minecraft:bedrock"));
    private static final Set<String> FIELDS=Set.of("id","x","y","z","keepPacked","components","Levels","primary_effect","secondary_effect");
    private static final Set<String> EFFECTS=Set.of("minecraft:speed","minecraft:haste","minecraft:resistance","minecraft:jump_boost","minecraft:strength","minecraft:regeneration");

    record Cursor(int lastCheckY,boolean beam,boolean checking,int levels){}
    private record Held(long residency,Cursor cursor){}
    private record Turn(Cursor cursor,boolean ambient,boolean activation,boolean deactivation){}
    private final LivePlayWorld world;
    private final TicketedStockLevel level;
    private final StockFluidFacts facts;
    private final LiveBlockPublications output;
    private final String dimension;
    private final Map<BlockPos,Held> cursors=new HashMap<>();
    private final Map<BlockPos,Long> declined=new HashMap<>();

    LiveStockBeacons(LivePlayWorld world,TicketedStockLevel level,StockFluidFacts facts,LiveBlockPublications output,String dimension){
        this.world=Objects.requireNonNull(world);this.level=Objects.requireNonNull(level);this.facts=Objects.requireNonNull(facts);
        this.output=Objects.requireNonNull(output);this.dimension=Objects.requireNonNull(dimension);
    }
    static boolean beaconState(int state){return state==BEACON;}
    static boolean valid(BlockPos pos,CompoundTag row){
        var f=row.children();
        if(!ID.equals(f.get("id"))||!new IntTag(pos.x()).equals(f.get("x"))||!new IntTag(pos.y()).equals(f.get("y"))||
                !new IntTag(pos.z()).equals(f.get("z"))||!FIELDS.containsAll(f.keySet())||
                f.get("keepPacked")!=null&&!new ByteTag((byte)0).equals(f.get("keepPacked"))||
                f.get("components")!=null&&!new CompoundTag(Map.of()).equals(f.get("components"))||
                f.get("Levels")!=null&&(!(f.get("Levels") instanceof IntTag n)||n.value()<0||n.value()>4))return false;
        for(var name:List.of("primary_effect","secondary_effect"))
            if(f.get(name)!=null&&(!(f.get(name) instanceof StringTag n)||!EFFECTS.contains(n.value())))return false;
        return true;
    }
    private static int savedLevels(CompoundTag row){return row.children().get("Levels") instanceof IntTag n?n.value():0;}
    Cursor cursor(BlockPos pos){var h=cursors.get(pos);return h==null?null:h.cursor();}
    void unload(BlockPos.ChunkPos col){cursors.keySet().removeIf(p->p.chunk().equals(col));declined.keySet().removeIf(p->p.chunk().equals(col));}
    void changed(LiveChunkEditor.Edit edit,int previous){
        if(edit.block()==null)return;
        if(beaconState(previous)&&!beaconState(edit.block().stateId())||!beaconState(previous)&&beaconState(edit.block().stateId())){
            var p=BlockPos.unpack(edit.block().packedPosition());cursors.remove(p);declined.remove(p);
        }
    }
    private WorldChunk held(int x,int z){
        var col=new ChunkPos(x>>4,z>>4);
        return level.fullResident(col)?level.lighting().column(col).map(c->c.world()).orElse(null):null;
    }
    private int baseLevels(BlockPos p,WorldChunk center){
        int levels=0;
        for(int step=1;step<=4;step++){
            int y=p.y()-step;
            if(y<center.minY())break;
            boolean whole=true;
            for(int x=p.x()-step;x<=p.x()+step&&whole;x++)for(int z=p.z()-step;z<=p.z()+step;z++){
                var body=held(x,z);if(body==null||y<body.minY()||y>=body.maxYExclusive())return -1;
                if(!facts.stockBeaconBase(body.block(x&15,y,z&15))){whole=false;break;}
            }
            if(!whole)break;levels=step;
        }
        return levels;
    }
    private Turn turn(BlockPos pos,WorldChunk center,Cursor b,long time){
        int checkY,last=b.lastCheckY();boolean checking=b.checking(),beam=b.beam();
        if(last<pos.y()){checkY=pos.y();checking=false;last=pos.y()-1;}else checkY=last+1;
        int top=center.height(WorldChunk.Heightmap.WORLD_SURFACE,pos.x()&15,pos.z()&15);
        if(top<=pos.y()||top>center.maxYExclusive())return null;
        for(int i=0;i<10&&checkY<=top;i++){
            int state=center.block(pos.x()&15,checkY,pos.z()&15);
            if(facts.stockBeaconBeam(state))checking=true;
            else if(!checking||LIGHT.dampening(state)>=15&&state!=BEDROCK){checking=false;last=top;break;}
            checkY++;last++;
        }
        int previous=b.levels(),levels=previous;boolean ambient=false,activation=false,deactivation=false;
        if(time%80==0){
            if(beam){levels=baseLevels(pos,center);if(levels<0)return null;}
            ambient=levels>0&&beam;
        }
        if(last>=top){
            last=center.minY()-1;beam=checking;
            activation=previous==0&&levels>0;deactivation=previous>0&&levels==0;
        }
        return new Turn(new Cursor(last,beam,checking,levels),ambient,activation,deactivation);
    }
    private void decline(BlockPos p,long residency){cursors.remove(p);declined.put(p,residency);}
    boolean tickRow(BlockPos.ChunkPos column,CompoundTag row)throws IOException{
        var fields=row.children();if(!ID.equals(fields.get("id")))return false;
        if(!(fields.get("x") instanceof IntTag x)||!(fields.get("y") instanceof IntTag y)||!(fields.get("z") instanceof IntTag z))return true;
        var pos=new BlockPos(x.value(),y.value(),z.value());if(!pos.chunk().equals(column))return true;
        var col=new ChunkPos(x.value()>>4,z.value()>>4);long residency=level.fullResidencyOrder(col);
        if(residency==0)return true;
        if(Objects.equals(declined.get(pos),residency))return true;
        if(!facts.stockBeaconFactsReady()||level.hasRegisteredPlayers()||!world.stablePassiveSupport()||!valid(pos,row)||
                world.state(pos).orElse(-1)!=BEACON||!world.uniqueBlockEntity(pos,row)){
            decline(pos,residency);return true;
        }
        var center=held(pos.x(),pos.z());if(center==null){decline(pos,residency);return true;}
        var old=cursors.get(pos);
        Cursor b=old!=null&&old.residency()==residency?old.cursor():new Cursor(center.minY()-1,false,false,0);
        // The existing native load projection resets Levels; a stale or
        // externally changed value is not an instruction to adopt a beam.
        if(savedLevels(row)!=b.levels()){decline(pos,residency);return true;}
        var t=turn(pos,center,b,world.gameTime());
        if(t==null){decline(pos,residency);return true;}
        if(t.cursor().levels()!=b.levels()&&!world.commitStockBeaconLevels(pos,row,t.cursor().levels())){
            decline(pos,residency);return true;
        }
        cursors.put(pos,new Held(residency,t.cursor()));
        // Native pulse and construct_beacon recipients are provably absent.
        // Preserve the separate level sound stream and actual call order.
        if(t.ambient())sound(pos,"minecraft:block.beacon.ambient");
        if(t.activation())sound(pos,"minecraft:block.beacon.activate");
        else if(t.deactivation())sound(pos,"minecraft:block.beacon.deactivate");
        return true;
    }
    private void sound(BlockPos pos,String name){output.stockBlockSound(dimension,pos,name,1F,1F,output.soundSeeds(dimension).getAsLong());}
}
