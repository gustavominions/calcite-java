package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.game.ScheduledBlockTicks;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Real handed Anvil region pass on the existing no-rescue local owner. */
public final class StockHandedRegionFaultDrainTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(1,0);
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static ChunkNbtDocument disk(Path root,ChunkPos at)throws IOException{
        try(var f=AnvilRegionFile.openReadOnly(root.resolve("dimensions/minecraft/overworld/region"),at.regionX(),at.regionZ())){
            return ChunkNbtDocument.readFrom(f,at).orElseThrow();
        }
    }
    private static long age(ChunkNbtDocument doc){return ((LongTag)doc.tag().children().get("InhabitedTime")).value();}
    private static void seed(Path root,ChunkPos at,long age)throws IOException{
        try(var f=AnvilRegionFile.open(root.resolve("dimensions/minecraft/overworld/region"),at.regionX(),at.regionZ(),false)){
            var doc=ChunkNbtDocument.readFrom(f,at).orElseThrow();var fields=new LinkedHashMap<>(doc.tag().children());
            fields.put("InhabitedTime",new LongTag(age));doc.withTag(new CompoundTag(fields)).writeTo(f,AnvilCompression.DEFLATE,1);
        }
    }
    private static void load(TicketedStockLevel level)throws Exception{
        level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.ENDER_PEARL,31))));
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
        level.promoteWaitingBodies();level.settleBetweenTicks();
        check(level.blocksTicking(A)&&level.blocksTicking(B),"actual held stock bodies");
    }
    private static void add(TicketedStockLevel level,ChunkPos... pos)throws IOException{
        var cut=level.inhabitCut(new TicketedStockLevel.SpawnCandidates(289,List.of(pos)));
        for(var p:pos)cut.accept(p);cut.finish();
    }
    private static void exercise(Path root,boolean stale)throws Exception{
        SavedWorldStartTest.setUp(root);StockLocalBlockCommandOwnerTest.seed(root);seed(root,A,10);seed(root,B,20);
        var spec=new TicketedStockWorld.Spec(DIM,StockLocalBlockCommandOwnerTest.settings(root),SavedChunkTicks.stockOwner(),
                at->{throw new AssertionError("unexpected generation "+at);},w->new TicketedStockSimulation.Hooks(){
                    public void block(ScheduledBlockTicks.Owned t){}
                    public void fluid(ScheduledBlockTicks.Owned t){}
                    public void save(BlockPos.ChunkPos pos,SavedChunkTicks.Queues queues,long time){
                        throw new AssertionError("fault close recaptured scheduled work");
                    }
                },2,2,true,1,1,()->true,t->{});
        byte[] foreign=null;
        try(var save=SavedWorldStart.open(root)){
            var owner=new TicketedStockWorld.MultiDimension(save,List.of(spec));boolean frozen=false;
            try{
                var level=owner.level(DIM);load(level);var gate=new PhysicalRegionGate(save,root);
                add(level,B,A);long cutTime=owner.gameTime();
                try(var held=gate.hold()){
                    check(level.beginInhabitedCheckpoint(cutTime)&&!level.pollInhabitedCheckpoint(),"physical accepted immutable pass");
                    check(age(disk(root,A))==10&&age(disk(root,B))==20,"worker not held");
                    // Later mutable increments belong only to the faulting
                    // owner, and must never be captured by its drain.
                    add(level,A);add(level,A,B);
                    check(level.inhabitedTime(A).orElseThrow()==13&&level.inhabitedTime(B).orElseThrow()==22,"fault-only deltas absent");
                    if(stale){
                        var folder=root.resolve("dimensions/minecraft/overworld/region");
                        try(var file=AnvilRegionFile.open(folder,0,0,true)){
                            var doc=ChunkNbtDocument.readFrom(file,A).orElseThrow();
                            var tags=new LinkedHashMap<>(doc.tag().children());tags.put("LastUpdate",new LongTag(cutTime+1));
                            foreign=doc.withTag(new CompoundTag(tags)).bytes();
                            file.write(A,foreign,AnvilCompression.DEFLATE,9);
                        }
                    }
                    owner.freezeHandedFunctionFault();frozen=true;
                }
                if(stale){
                    try{owner.drainHandedFunctionFault();throw new AssertionError("stale physical receipt accepted");}
                    catch(IOException refused){check(refused.getMessage().contains("handed region"),"wrong failure "+refused);}
                    check(Arrays.equals(foreign,disk(root,A).bytes())&&age(disk(root,B))==20,"fault drain retried stale region");
                }else{
                    owner.drainHandedFunctionFault();
                    check(age(disk(root,A))==11&&age(disk(root,B))==21,"unhanded live region state escaped fault");
                    check(((LongTag)disk(root,A).tag().children().get("LastUpdate")).value()==cutTime,"wrong accepted turn");
                }
                try{owner.gameTime();throw new AssertionError("fault owner reusable");}catch(IllegalStateException expected){}
            }finally{if(!frozen)owner.close();}
        }
        try(var reopened=SavedWorldStart.open(root)){
            var storage=reopened.openStockChunkStorage(DIM,spec.settings(),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
            var a=storage.load(A).orElseThrow().document();var b=storage.load(B).orElseThrow().document();
            if(stale)check(Arrays.equals(foreign,a.bytes())&&age(b)==20,"refused physical cut changed on cold reopen");
            else check(age(a)==11&&age(b)==21,"cold exact accepted rows");
        }
    }
    public static void main(String... args)throws Exception{
        var tmp=Files.createTempDirectory("stock-handed-region-fault");
        try{
            exercise(Files.createDirectory(tmp.resolve("accepted")),false);
            exercise(Files.createDirectory(tmp.resolve("stale")),true);
            System.out.println("actual handed region fault drain: two accepted physical ages11/21, unhanded13/22 discarded, stale physical CAS refuses both and cold reopen exact");
        }finally{try(var paths=Files.walk(tmp)){for(var at:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(at);}}
    }
}
