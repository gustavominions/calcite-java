package calcite.world;

import calcite.ServerMain;
import calcite.runtime.*;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

public final class ManagedLiveTicketRuntimeTest {
    private static final String NAME="local:realm",TYPE="minecraft:the_end",GEN="minecraft:end";
    private static final ChunkPos CENTER=new ChunkPos(100,100);
    private static final CompoundTag DESCRIPTOR=new CompoundTag(Map.of("seed",new LongTag(5),"dimension_type",new StringTag(TYPE),"generator",new StringTag(GEN)));
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static Path region(Path root){return root.resolve("dimensions/local/realm/region/r.3.3.mca");}
    private static byte[] row(Path root)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(region(root).getParent(),3,3)){return file.read(CENTER).orElseThrow();}
    }
    private static TicketedStockWorld.MultiDimension world(SavedWorldStart save,Path assets)throws IOException{
        var generator=save.stockGeneration("minecraft:overworld",SurfaceAssets.open(assets.resolve("surface.json.gz")),
                CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
        return new TicketedStockWorld.MultiDimension(save,List.of(new TicketedStockWorld.Spec(generator,SavedChunkTicks.stockOwner(),
                unused->TicketedStockWorld.MultiDimension.headlessHooks(),2,2,1,1,()->false,time->{})));
    }
    private static void await(TicketedStockWorld.MultiDimension world,TicketedStockWorld.MultiDimension.ManagedHeadless handle)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
        while(!handle.ready()){check(System.nanoTime()-deadline<0,"timeout waiting for actual FULL holder");world.tick();Thread.sleep(2);}
    }
    @FunctionalInterface interface Attempt{void run()throws Exception;}
    private static void refuse(Attempt a,String reason)throws Exception{try{a.run();}catch(IOException expected){return;}throw new AssertionError(reason);}
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        Path tmp=Files.createTempDirectory("managed-live-ticket"),root=tmp.resolve("world"),journal=tmp.resolve("journal");
        try{
            StockWorldInitializer.createFlat(root,assets,77);
            try(var save=SavedWorldStart.open(root)){save.createManagedRealm("local",NAME,DESCRIPTOR,assets);}
            // Interrupt the actual ticket worker at the durable journal/physical
            // publication boundary, not at a detached generation fixture.
            try(var save=SavedWorldStart.open(root);
                var lease=save.openManagedRuntime("local",NAME,DESCRIPTOR,assets,CENTER,journal);
                var world=world(save,assets);
                var handle=world.openManaged(lease)){
                lease.witness(()->{throw new IOException("interrupted actual runtime journal cut");});
                check(handle.seed()==5,"private generator seed");
                var clock=save.prepareStockClockSave();
                refuse(()->clock.checkpoint(clock.start().metadata().time()+1,clock.start().clocks(),1,null),"root metadata crossed private journal identity");
                try{world.level(NAME);throw new AssertionError("private dimension leaked into public realm lookup");}
                catch(IllegalArgumentException expected){}
                await(world,handle);
                throw new AssertionError("worker did not reach interruption");
            }catch(IOException|UncheckedIOException expected){
                check(expected.toString().contains("interrupted")||expected.toString().contains("retained"),expected.toString());
            }
            check(Files.notExists(region(root)),"interrupted runtime unexpectedly wrote physical body");
            var logs=OfflineWorldRecovery.journals(journal);int count=0;
            for(var log:logs.values())for(var batch:RescueJournalFrames.read(log).batches())count+=batch.records().size();
            check(count==1,"actual managed runtime durable record missing");
            // Wrong journal binding and existing receipt refuse before replay.
            var foreign=Files.createDirectory(tmp.resolve("foreign"));for(var log:logs.entrySet())Files.write(foreign.resolve(log.getKey()),log.getValue());
            try(var save=SavedWorldStart.open(root)){
                refuse(()->save.openManagedRuntime("local",NAME,DESCRIPTOR,assets,CENTER,foreign),"foreign journal admitted");
                refuse(()->save.openManagedRuntime("local",NAME,DESCRIPTOR,assets,new ChunkPos(101,100),journal),"wrong center admitted");
                refuse(()->save.snapshotManagedRealm("local",NAME,DESCRIPTOR),"unflushed managed snapshot admitted");
            }
            // Cold journal recovery feeds the actual managed ticket level;
            // release and unload the same worker/owner, then repeat the CLI.
            try(var save=SavedWorldStart.open(root);
                var lease=save.openManagedRuntime("local",NAME,DESCRIPTOR,assets,CENTER,journal);
                var world=world(save,assets);
                var handle=world.openManaged(lease)){
                await(world,handle);check(handle.seed()==5&&save.commandSeed()==77,"independent root/managed seeds");
            }
            check(ChunkNbtDocument.read(row(root)).status().orElseThrow().equals("minecraft:full"),"actual FULL persisted");
            byte[] physical=Files.readAllBytes(region(root));
            for(var image:OfflineWorldRecovery.journals(journal).values())check(RescueJournalFrames.read(image).batches().isEmpty(),"drain did not retire exact journal");
            check(ServerMain.run(new String[]{"--run-managed-world",root.toString(),NAME,TYPE,GEN,"5",assets.toString(),"100","100",journal.toString()})==0,"actual private runtime CLI");
            check(Arrays.equals(physical,Files.readAllBytes(region(root))),"repeat private runtime rewrote retained body");
            var secondName="local:second";var secondDescriptor=new CompoundTag(Map.of("seed",new LongTag(12),"dimension_type",new StringTag(TYPE),"generator",new StringTag(GEN)));
            try(var save=SavedWorldStart.open(root)){save.createManagedRealm("local",secondName,secondDescriptor,assets);}
            var secondJournal=tmp.resolve("journal2");
            check(ServerMain.run(new String[]{"--run-managed-world",root.toString(),secondName,TYPE,GEN,"12",assets.toString(),"100","100",secondJournal.toString()})==0,"fresh managed runtime CLI");
            try(var file=AnvilRegionFile.openReadOnly(root.resolve("dimensions/local/second/region"),3,3)){
                check(!Arrays.equals(row(root),file.read(CENTER).orElseThrow()),"distinct managed owner seed had same raw FULL");
            }
            for(var image:OfflineWorldRecovery.journals(secondJournal).values())check(RescueJournalFrames.read(image).batches().isEmpty(),"fresh managed runtime drain did not retire journal");
            System.out.println("private managed MultiDimension: one actual ticket worker journal cut, cold physical FULL recovery, real holder unload and journal retirement, exact CLI cold reopen, no public realm/foreign binding");
        }finally{try(var paths=Files.walk(tmp)){for(var file:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
    }
}
