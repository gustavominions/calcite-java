package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.Path;
import java.util.*;

import static calcite.runtime.StockProductionHeadlessFrameFixture.*;

/** Actual published/withdrawn FULL residence; the physical neighbor
 * deliberately remains admitted but is unavailable to native found. */
public final class StockClosedHangingFixture {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos SOURCE=new ChunkPos(380,90),EAST=new ChunkPos(381,90);
    private static StockHeadlessFrame.Body frame(){
        return new StockHeadlessFrame.Body(new UUID(1793,12100),new BlockPos(SOURCE.x()*16+14,70,SOURCE.z()*16+10),2,false,true);
    }
    private static StockHeadlessPainting.Body painting(){
        return new StockHeadlessPainting.Body(new UUID(1793,12101),new BlockPos(SOURCE.x()*16+13,75,SOURCE.z()*16+5),2,"minecraft:alban",1,1,true);
    }
    private static StockHeadlessPainting.Body east(){
        return new StockHeadlessPainting.Body(new UUID(1793,12102),new BlockPos(EAST.x()*16,70,SOURCE.z()*16+10),2,"minecraft:pointer",4,4,true);
    }
    private static List<CompoundTag> sourceRows(){
        return List.of(StockProductionHeadlessFrameFixture.row(frame()),StockHeadlessPaintingBodyTest.row(painting()));
    }
    private static List<CompoundTag> eastRows(){return List.of(StockHeadlessPaintingBodyTest.row(east()));}
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    public static void prepare(Path root)throws Exception{
        var blocks=StockProductionPaintingFixture.supportBlocks(List.of(painting(),east()));
        var reg=VanillaWorldRegistries.v26_4_1();
        blocks.put(frame().support(),reg.blockStates().decode(new StringTag("minecraft:stone")));
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
            var pos=new ChunkPos(SOURCE.x()+x,SOURCE.z()+z);var local=new HashMap<BlockPos,Integer>();
            for(var e:blocks.entrySet())if(e.getKey().x()>>4==pos.x()&&e.getKey().z()>>4==pos.z())local.put(e.getKey(),e.getValue());
            seed(root,pos,pos.equals(SOURCE)?sourceRows():pos.equals(EAST)?eastRows():List.of(),local);
        }
    }
    public static void exercise(PreparedCohortService.TicketedWorld owner,SavedWorldStart save)throws Exception{
        owner.handedMillis(23456L);owner.stockGameRules().set("spawn_mobs",0);owner.stockGameRules().set("entity_drops",0);
        var level=owner.level(DIM);var items=owner.liveItems(DIM).orElseThrow();var disk=save.stockEntityStorage(DIM);
        eq(level.holdPregen(SOURCE),true,"direct source FULL permit");
        eq(level.holdPregen(EAST),true,"direct east FULL permit");
        try{
            StockLocalBlockCommandOwnerTest.load(level,SOURCE);StockLocalBlockCommandOwnerTest.load(level,EAST);
            level.promoteWaitingBodies();level.settleBetweenTicks();
            eq(level.fullResident(SOURCE),true,"source published");eq(level.fullResident(EAST),true,"east published");
            items.activate(SOURCE);items.activate(EAST);reserved(save,3);
            // Native other body's AABB strictly overlaps the ordinary frame.
            eq(frame().popBox().intersects(east().popBox()),true,"actual closed blocker");
            eq(level.unholdPregen(EAST),true,"withdraw neighboring FULL owner");
            level.settleBetweenTicks();
            eq(level.fullResidencyOrder(EAST),0L,"native known closed publication");
            eq(items.loadedColumns().contains(EAST),true,"old candidate source still resident in owner index");
            turns(items,SOURCE,1,101);reserved(save,3);
            eq(level.fullResidencyOrder(EAST),0L,"no new neighbor demand");
            eq(disk.read(SOURCE).entities(),sourceRows(),"closed neighbor omitted, supported source survives");
            eq(items.headlessFrameIndexRows(SOURCE),1,"survival retains frame check owner");
            eq(items.headlessPaintingIndexRows(SOURCE),1,"survival retains painting check owner");
            eq(disk.read(EAST).entities(),eastRows(),"closed physical neighbor unmodified");
            items.unload(EAST);
            // Explicit test acquisition, not an entity request: the
            // same exact geometry is now an open, admitted blocker.
            try(var held=held(owner,SOURCE)){
                reserved(save,4);eq(level.fullResident(EAST),true,"open control");
                turns(items,SOURCE,102,201);
                eq(disk.read(SOURCE).entities(),sourceRows(),"next native check not due");
                turns(items,SOURCE,202,202);reserved(save,4);
                eq(disk.read(SOURCE).entities(),List.of(StockHeadlessPaintingBodyTest.row(painting())),"open same blocker breaks frame");
                eq(disk.read(EAST).entities(),eastRows(),"open non-ticking neighbor unchanged");
                eq(items.views().size(),0,"no drops");
                items.unload(SOURCE);items.unload(EAST);
            }
        }finally{eq(level.unholdPregen(SOURCE),true,"release source");}
    }
    public static void cold(Path root)throws Exception{
        var disk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));
        eq(disk.read(SOURCE).entities(),List.of(StockHeadlessPaintingBodyTest.row(painting())),"cold exact source");
        eq(disk.read(EAST).entities(),eastRows(),"cold exact neighbor");
    }
}
