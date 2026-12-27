package calcite.runtime;

import calcite.game.ChunkTickets;
import calcite.game.PlayerInventory;
import calcite.game.ScheduledBlockTicks;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

/** Actual ordinary inventory map drawing against physical held dry chunks. */
public final class StockDryMapRasterOwnerTest {
    private static final String OVER="minecraft:overworld";
    private static final int CX=-976,CZ=-992;
    private static final byte[] BLANK=new byte[16384];
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static StockMapScaling.MapData map(int cx,int cz){
        return new StockMapScaling.MapData(OVER,cx,cz,4,true,false,false);
    }
    private static void saveMap(Path p,StockMapScaling.MapData data)throws IOException{
        Files.write(p,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data.packedData()))))));
    }
    private static StockLockedMapDelivery.Pose pos(String name,double x,double z){
        return new StockLockedMapDelivery.Pose(name,OVER,x,z,0,false,OptionalLong.of(0));
    }
    private static StockPlayInventoryOwner inventory(SavedWorldStart world,StockMapScaling maps,Path root,int serial,int id,int slot)throws Exception{
        var slots=new PlayerInventory<Stack>();
        slots.setSlot(slot,0,new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(id)))));
        var uuid=new UUID(1729,serial);var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        files.save(uuid,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),slots,0));
        return new StockPlayInventoryOwner(files.load(uuid).orElseThrow().data(),0,()->true,null,maps,world.stockPlayerInventory());
    }
    private static Optional<PlayMapPackets.ColorPatch> patch(List<byte[]> out,int id)throws IOException{
        if(out.isEmpty())return Optional.empty();eq(out.size(),1);
        var value=PlayMapPackets.decode(out.removeFirst());eq(value.mapId(),id);eq(value.locked(),false);
        return value.patch();
    }
    private static void planChecks(){
        // Exact corner sweep: native step 14 starts at x126, then its
        // changed pixel forces x127 on the same turn; only odd edge
        // pixels pass dithering. The staged source must not be changed
        // even if the final sampled FULL column is missing.
        var map=map(CX,CZ);var pose=pos("a",80,112);
        var flat=new WorldChunk.DryMapPixel(11,-64,16);
        var result=StockDryMapRaster.draw(map,BLANK,pose,14,(dim,x,z,scale)->Optional.of(flat));
        eq(result.changed(),true);eq(result.minX(),126);eq(result.maxX(),127);eq(result.minY(),126);eq(result.maxY(),127);
        byte[] expected=BLANK.clone();expected[126+127*128]=45;expected[127+126*128]=45;
        eq(Arrays.equals(result.colors(),expected),true);eq(Arrays.equals(BLANK,new byte[16384]),true);
        var failure=StockDryMapRaster.draw(map,BLANK,pose,14,(dim,x,z,scale)->x==32&&z==16?Optional.empty():Optional.of(flat));
        eq(failure,null);eq(Arrays.equals(BLANK,new byte[16384]),true);
        var stable=StockDryMapRaster.draw(map,expected,pose,14,(dim,x,z,scale)->Optional.of(flat));
        eq(stable.changed(),false);eq(stable.colors()==expected,true);
    }
    private static void exercise(Path root)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);StockLocalBlockCommandOwnerTest.seed(root);
        var folder=Files.createDirectories(root.resolve("data/minecraft/maps"));
        var file=folder.resolve("7.dat");var bad=folder.resolve("8.dat");var wet=folder.resolve("9.dat");
        saveMap(file,map(CX,CZ));saveMap(bad,map(10000,10000));saveMap(wet,map(CX,CZ));
        byte[] before=Files.readAllBytes(file),badBefore=Files.readAllBytes(bad),wetBefore=Files.readAllBytes(wet),checkpoint;
        var journal=Files.createDirectory(root.resolveSibling("raster-rescue"));
        var spec=new TicketedStockWorld.Spec(OVER,StockLocalBlockCommandOwnerTest.settings(root),SavedChunkTicks.stockOwner(),
                at->{throw new AssertionError("map draw requested new chunk "+at);},
                owner->new TicketedStockSimulation.Hooks(){
                    public void block(ScheduledBlockTicks.Owned t){throw new AssertionError();}
                    public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError();}
                    public void save(calcite.game.BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time){}
                },2,2,true,1,1,()->false,t->{});
        byte[] finalColors=BLANK.clone();finalColors[126+127*128]=45;finalColors[127+126*128]=45;
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20);
            var world=new TicketedStockWorld(saved,spec)){
            eq(saved.realms().stream().anyMatch(r->r.name().equals(OVER)&&r.type().equals(OVER)&&!r.ceiling()),true);
            var level=world.level();var tickets=new ArrayList<TicketSavedData.Restored>();
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)tickets.add(new TicketSavedData.Restored(
                    new ChunkPos(x,z),new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,33)));
            level.restoreTickets(tickets);
            for(var at:level.fullDemand())StockLocalBlockCommandOwnerTest.load(level,at);
            var demand=Set.copyOf(level.fullDemand());var maps=saved.stockMapScaling();
            StockDryMapRaster.Read read=(dim,x,z,scale)->dim.equals(OVER)?level.stockDryMapPixel(x,z,scale):Optional.empty();
            var invA=inventory(saved,maps,root,1,7,0); // selected hand: native drawing
            var invB=inventory(saved,maps,root,2,7,9); // actual matching holder, not in hand
            var poseA=new AtomicReference<>(pos("a",10000,112)); // three clipped steps must advance
            var outA=new ArrayList<byte[]>();var outB=new ArrayList<byte[]>();byte[] rejected=null;
            try(var a=maps.carrier(invA,()->true,poseA::get,read);
                var b=maps.carrier(invB,()->true,()->pos("b",8000,8000),read)){
                for(int step=1;step<=16;step++){
                    if(step==4)poseA.set(pos("a",80,112));
                    a.tick(group->{outA.addAll(group);return true;});
                    var aPatch=patch(outA,7);
                    if(step==1)eq(aPatch,Optional.of(new PlayMapPackets.ColorPatch(0,0,128,128,BLANK)));
                    else if(step==14)eq(aPatch,Optional.of(new PlayMapPackets.ColorPatch(126,126,2,2,new byte[]{0,45,45,0})));
                    else eq(aPatch.isEmpty(),true);
                    boolean accept=step!=14;
                    b.tick(group->{outB.addAll(group);return accept;});
                    if(step==14){eq(outB.size(),1);rejected=outB.getFirst().clone();}
                    else if(step==15){eq(outB.size(),1);eq(Arrays.equals(rejected,outB.getFirst()),true);}
                    var bPatch=patch(outB,7);
                    if(step==1)eq(bPatch,Optional.of(new PlayMapPackets.ColorPatch(0,0,128,128,BLANK)));
                    else if(step==14||step==15)eq(bPatch,Optional.of(new PlayMapPackets.ColorPatch(126,126,2,2,new byte[]{0,45,45,0})));
                    else eq(bPatch.isEmpty(),true);
                    eq(Arrays.equals(maps.snapshot(7).contents().colors().value(),step<14?BLANK:finalColors),true);
                    eq(Arrays.equals(before,Files.readAllBytes(file)),true);
                }
            }
            var badPose=new AtomicReference<>(pos("bad",10000,10000));var out=new ArrayList<byte[]>();
            var inv=inventory(saved,maps,root,3,8,0);
            try(var missing=maps.carrier(inv,()->true,badPose::get,read)){
                missing.tick(group->{out.addAll(group);return true;});
                eq(out.size(),0);eq(Arrays.equals(maps.snapshot(8).contents().colors().value(),BLANK),true);
                badPose.set(pos("bad",500000,500000));missing.tick(group->{out.addAll(group);return true;});
                eq(out.size(),0); // owner-wide refusal cannot publish stale pixels after a missed turn
            }
            // A visible wet block in the final consecutive sample
            // invalidates a staged cut AFTER the first valid pixel
            // would have changed. It must not publish either pixel.
            int water=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:water"));
            eq(level.lighting().replace(new BlockPos(32,0,16),water).isPresent(),true);
            var invWet=inventory(saved,maps,root,4,9,0);
            try(var wetMap=maps.carrier(invWet,()->true,()->pos("wet",80,112),read)){
                for(int step=1;step<=16;step++){
                    wetMap.tick(group->{out.addAll(group);return true;});
                    var observed=patch(out,9);
                    if(step==1)eq(observed,Optional.of(new PlayMapPackets.ColorPatch(0,0,128,128,BLANK)));
                    else eq(observed.isEmpty(),true);
                    eq(Arrays.equals(maps.snapshot(9).contents().colors().value(),BLANK),true);
                    eq(Arrays.equals(wetBefore,Files.readAllBytes(wet)),true);
                }
            }
            eq(Set.copyOf(level.fullDemand()),demand);
            saved.rescueTick(16);saved.checkpointStockMapFrames();
            checkpoint=Files.readAllBytes(file);eq(Arrays.equals(before,checkpoint),false);
            eq(Arrays.equals(badBefore,Files.readAllBytes(bad)),true);
            eq(Arrays.equals(wetBefore,Files.readAllBytes(wet)),true);
        }
        Files.write(file,before);
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(checkpoint,Files.readAllBytes(file)),true);
            eq(Arrays.equals(saved.stockMapScaling().snapshot(7).contents().colors().value(),finalColors),true);
            eq(saved.stockMapScaling().snapshot(7).locked(),false);
        }
    }
    public static void main(String[] args)throws Exception{
        planChecks();var root=Files.createTempDirectory("stock-dry-map-direct");
        try{exercise(root.resolve("positive"));System.out.println("native dry raster: clipped steps advance, held FULL corner draw + consecutive/dither, two changed pixels, exact per-holder 2x2 patch/retry, atomic missing/wet-cell refusal, physical checkpoint/rescue");}
        finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
