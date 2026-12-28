package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.IntFunction;

import static calcite.runtime.StockProductionHeadlessFrameFixture.*;

/** Actual held world: move the same body vertically, then across a
 * physical entity-sidecar column, and keep its native due turn. */
public final class StockLocalHangingMoveFixture {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos SOURCE=new ChunkPos(370,90),TARGET=new ChunkPos(371,90),NEIGHBOR=new ChunkPos(372,90);
    private static final UUID FRAME=new UUID(1793,12001);
    private static final BlockPos START=new BlockPos(5935,70,1445),VERTICAL=new BlockPos(5935,79,1445),CROSS=new BlockPos(5950,79,1445);
    private static StockHeadlessFrame.Body frame(BlockPos at){return new StockHeadlessFrame.Body(FRAME,at,2,false,true);}
    private static StockHeadlessPainting.Body neighbor(){return new StockHeadlessPainting.Body(new UUID(1793,12002),
            new BlockPos(5952,78,1445),2,"minecraft:pointer",4,4,true);}
    private static StockHeadlessPainting.Body movedNeighbor(){
        var b=neighbor();return new StockHeadlessPainting.Body(b.uuid(),new BlockPos(5953,75,1445),b.direction(),b.variant(),b.width(),b.height(),b.silent());
    }
    private static void eq(Object a,Object b,String note){if(!Objects.equals(a,b))throw new AssertionError(note+": "+a+" != "+b);}
    private static List<CompoundTag> framed(BlockPos at){return List.of(StockProductionHeadlessFrameFixture.row(frame(at)));}
    private static List<CompoundTag> neighborRow(){return List.of(StockHeadlessPaintingBodyTest.row(neighbor()));}
    private static String command(BlockPos at){return "data modify entity "+FRAME+" block_pos set value [I;"+at.x()+","+at.y()+","+at.z()+"]";}
    public static String command(int stage){return switch(stage){
        case 0->command(new BlockPos(6000,70,1445)); // native distance refusal
        case 1->command(VERTICAL);
        case 2->command(CROSS);
        case 3->"data modify entity "+neighbor().uuid()+" block_pos set value [I;5953,75,1445]";
        default->throw new IllegalArgumentException();};}
    public static String invalidPath(){return "data modify entity "+FRAME+" Pos set value [I;5935,79,1445]";}
    public static void prepare(Path root)throws Exception{
        var blocks=StockProductionPaintingFixture.supportBlocks(List.of(neighbor(),movedNeighbor()));
        var reg=VanillaWorldRegistries.v26_4_1();int stone=reg.blockStates().decode(new StringTag("minecraft:stone"));
        for(var at:List.of(START,VERTICAL,CROSS))blocks.put(frame(at).support(),stone);
        for(int x=-1;x<=3;x++)for(int z=-1;z<=1;z++){
            var pos=new ChunkPos(SOURCE.x()+x,SOURCE.z()+z);var local=new HashMap<BlockPos,Integer>();
            for(var e:blocks.entrySet())if((e.getKey().x()>>4)==pos.x()&&(e.getKey().z()>>4)==pos.z())local.put(e.getKey(),e.getValue());
            seed(root,pos,pos.equals(SOURCE)?framed(START):pos.equals(NEIGHBOR)?neighborRow():List.of(),local);
        }
    }
    public static void exercise(PreparedCohortService.TicketedWorld owner,SavedWorldStart save,IntFunction<String> next)throws Exception{
        owner.handedMillis(23456L);owner.stockGameRules().set("spawn_mobs",0);owner.stockGameRules().set("entity_drops",0);
        var disk=save.stockEntityStorage(DIM);var items=owner.liveItems(DIM).orElseThrow();
        try(var initial=held(owner,SOURCE);var target=held(owner,TARGET)){
            reserved(save,2);
            turns(items,SOURCE,1,50);
            String outside=next.apply(0);eq(outside,command(0),"only exact local command queued");
            eq(StockLocalHangingCommand.execute(outside,owner),false,"native block_pos distance refuses");
            eq(disk.read(SOURCE).entities(),framed(START),"failed move unchanged");
            eq(StockLocalHangingCommand.execute(next.apply(1),owner),true,"actual same-column move");
            reserved(save,2);
            eq(disk.read(SOURCE).entities(),framed(VERTICAL),"native vertical saved Pos and block_pos");
            turns(items,SOURCE,51,100);
            eq(disk.read(SOURCE).entities(),framed(VERTICAL),"native check not due");
            eq(StockLocalHangingCommand.execute(next.apply(2),owner),true,"actual cross-column move");
            reserved(save,2);eq(disk.read(SOURCE).entities(),List.of(),"source physical slot removed");
            eq(disk.read(TARGET).entities(),framed(CROSS),"actual destination saved UUID, Pos and block_pos");
            eq(disk.read(NEIGHBOR).entities(),neighborRow(),"neighbor untouched before check");
            // The native interval follows the same body across two
            // sections, not a fresh load. It sees the already-held
            // crossing neighbor and breaks immediately on due turn101.
            turns(items,TARGET,101,101);
            reserved(save,2);
            eq(disk.read(TARGET).entities(),List.of(),"native neighbor overlap at preserved due tick");
            eq(disk.read(NEIGHBOR).entities(),neighborRow(),"non-ticking neighbor unchanged");
            eq(items.views().size(),0,"no unauthorized drops");
            turns(items,NEIGHBOR,1,50);
            eq(StockLocalHangingCommand.execute(next.apply(3),owner),true,"actual held painting move");
            reserved(save,2);
            var moved=List.of(StockHeadlessPaintingBodyTest.row(movedNeighbor()));
            eq(disk.read(NEIGHBOR).entities(),moved,"native painting recomputed box center");
            turns(items,NEIGHBOR,51,101);
            eq(disk.read(NEIGHBOR).entities(),moved,"moved supported painting remains at actual due");
            items.unload(SOURCE);items.unload(TARGET);items.unload(NEIGHBOR);
        }
    }
    public static void cold(Path root)throws Exception{
        var disk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));
        eq(disk.read(SOURCE).entities(),List.of(),"cold source cleared");
        eq(disk.read(TARGET).entities(),List.of(),"cold destination cleared at native due");
        eq(disk.read(NEIGHBOR).entities(),List.of(StockHeadlessPaintingBodyTest.row(movedNeighbor())),"cold exact moved painting");
    }
}
