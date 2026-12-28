package calcite.world;

import calcite.ServerMain;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Actual independent managed Overworld noise and native read-only seed query.
 * No synthetic player, positive animal pack or natural slime spawning. */
public final class ManagedOwnSeedRuntimeTest {
    private static final ChunkPos AT=new ChunkPos(2,2);
    private static final String A="local:seed_a",B="local:seed_b",TYPE="minecraft:overworld";
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static CompoundTag descriptor(long seed){return new CompoundTag(Map.of("seed",new LongTag(seed),"dimension_type",new StringTag(TYPE),"generator",new StringTag(TYPE)));}
    private static Path folder(Path root,String name){return root.resolve("dimensions/local/"+name.substring(6));}
    private static TicketedStockWorld.MultiDimension world(SavedWorldStart save,Path assets)throws IOException{
        var generation=save.stockGeneration(TYPE,SurfaceAssets.open(assets.resolve("surface.json.gz")),CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
        return new TicketedStockWorld.MultiDimension(save,List.of(new TicketedStockWorld.Spec(generation,SavedChunkTicks.stockOwner(),unused->TicketedStockWorld.MultiDimension.headlessHooks(),2,2,1,1,()->false,time->{})));
    }
    private static void await(TicketedStockWorld.MultiDimension world,TicketedStockWorld.MultiDimension.ManagedHeadless handle)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(180);
        while(!handle.ready()){check(System.nanoTime()-deadline<0,"actual managed Overworld FULL timeout");world.tick();Thread.sleep(2);}
    }
    private static byte[] terrain(Path root,String name)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(folder(root,name).resolve("region"),0,0)){
            return region.read(AT).orElseThrow();
        }
    }
    private static void query(SavedWorldStart save,TicketedStockWorld.MultiDimension.ManagedHeadless handle,long seed,boolean slime)throws Exception{
        var actual=handle.query("seed");
        var wanted=StockPlayerCommands.execute("seed",List.of(),1,true,4,new StockPlayerCommands.World(seed,"normal"),0,TYPE,Optional.empty()).orElseThrow().getFirst();
        check(actual.result().orElseThrow()==(int)seed&&Arrays.equals(actual.packet(),wanted)&&handle.seed()==seed,"actual native managed seed response differs");
        check(handle.slimeChunk()==slime,"actual managed slime chunk classification differs");
        var difficulty=handle.query("difficulty");check(difficulty.result().orElseThrow()==2,"native local difficulty query differs");
        var clock=save.stockClockStart().clocks().global().clocks().stream().filter(c->c.name().equals(TYPE)).findFirst().orElseThrow();
        var time=handle.query("time query time");
        var timePacket=StockPlayerCommands.execute("time query time",List.of(),1,true,4,new StockPlayerCommands.World(seed,"normal"),0,TYPE,Optional.of(clock)).orElseThrow().getFirst();
        check(time.result().orElseThrow()==(int)(clock.totalTicks()%Integer.MAX_VALUE)&&Arrays.equals(time.packet(),timePacket),"native managed effective default clock query differs");
        check(handle.query("time query gametime").result().orElseThrow()==0,"native shared age query advanced");
        try{handle.query("time set 0");throw new AssertionError("private mutating command admitted");}
        catch(IOException wantedFailure){check(wantedFailure.getMessage().contains("read-only"),wantedFailure.toString());}
    }
    private static void nativeVectors(){
        for(long seed:new long[]{0,1103}){
            var rows=new ArrayList<String>();for(int x=-4;x<4;x++)for(int z=-4;z<4;z++)if(WorldgenRandom.slimeChunk(seed,x,z))rows.add(x+","+z);
            String expected=seed==0?"-2,0 1,-3 2,-3 2,2":"-3,-1 -3,2 -2,0 -1,3 1,0 2,-3 2,0 3,-4";
            check(String.join(" ",rows).equals(expected),"native slime chunk vectors "+seed);
        }
        int[][] points={{100000,-1874997},{100002,-1874995},{46341,-46341},{100000,3},{-70000,25000}};
        for(int i=0;i<points.length;i++)check(WorldgenRandom.slimeChunk(1103,points[i][0],points[i][1])==(i<3),"native wrapped int product "+i);
    }
    public static void main(String[] args)throws Exception{
        nativeVectors();Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        Path tmp=Files.createTempDirectory("managed-own-seed"),root=tmp.resolve("world"),ja=tmp.resolve("journal-a"),jb=tmp.resolve("journal-b");
        try{
            StockWorldInitializer.createFlat(root,assets,77);
            try(var save=SavedWorldStart.open(root)){
                save.createManagedRealm("local",A,descriptor(0),assets);save.createManagedRealm("local",B,descriptor(1103),assets);
                save.createManagedRealm("local","local:positive",descriptor(12),assets);
            }
            // Native first draw for seed12 at this center is positive.
            // Refuse before any receipt, generation, journal or publication.
            try(var save=SavedWorldStart.open(root)){
                try(var ignored=save.openManagedRuntime("local","local:positive",descriptor(12),assets,AT,tmp.resolve("refused-journal"))){
                    throw new AssertionError("positive initial farm admitted by negative-only owner");
                }catch(IOException refusal){check(refusal.getMessage().contains("zero first roll"),refusal.toString());}
            }
            check(!Files.exists(tmp.resolve("refused-journal"))&&!Files.exists(ManagedRuntimeLease.receiptPath(root,"local:positive"))&&
                    !Files.exists(folder(root,"local:positive").resolve("region/r.0.0.mca")),"positive first roll refusal mutated owner");
            if(args.length==1&&args[0].equals("refusal-only")){System.out.println("native positive first roll refused before managed receipt/generation; 133 slime vectors");return;}
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",A,descriptor(0),assets,AT,ja);var world=world(save,assets);var handle=world.openManaged(lease)){
                lease.witness(()->{throw new IOException("controlled real noise FULL journal cut");});
                await(world,handle);
                throw new AssertionError("expected actual journal interruption");
            }catch(IOException|UncheckedIOException expected){check(expected.toString().contains("controlled real noise")||expected.toString().contains("retained"),expected.toString());}
            check(!Files.exists(folder(root,A).resolve("region/r.0.0.mca")),"managed actual noise terrain before durable journal cut");
            byte[] expected=null;int records=0;
            for(var raw:OfflineWorldRecovery.journals(ja).values())for(var batch:RescueJournalFrames.read(raw).batches())for(var record:batch.records()){
                if(!record.key().endsWith("/region/c.2.2.chunk"))throw new AssertionError("unexpected actual noise journal record");
                records++;byte[] payload=record.payload();expected=AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(payload,5,payload.length));
            }
            check(records==1&&expected!=null,"real managed noise journal record missing");
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",A,descriptor(0),assets,AT,ja);var world=world(save,assets);var handle=world.openManaged(lease)){
                check(Arrays.equals(expected,terrain(root,A)),"actual cold noise bytes differ from journal");await(world,handle);query(save,handle,0,true);
            }
            byte[] a=terrain(root,A);check(Arrays.equals(expected,a),"read-only query changed actual noise body");
            try(var save=SavedWorldStart.open(root);var lease=save.openManagedRuntime("local",B,descriptor(1103),assets,AT,jb);var world=world(save,assets);var handle=world.openManaged(lease)){
                await(world,handle);query(save,handle,1103,false);
            }
            byte[] b=terrain(root,B);check(!Arrays.equals(a,b),"independent managed noise seeds generated identical terrain");
            var codec=SavedChunkTicks.stockOwner();var ca=ChunkNbtDocument.read(a);var cb=ChunkNbtDocument.read(b);
            var settings=StockSpawnSettings.load(assets.resolve("server-26.4.1.jar"));
            check(settings.provesNoInitialFarm(0,AT,SavedChunkFeed.decodeStock(ca,BOUNDS).world())&&settings.provesNoInitialFarm(1103,AT,SavedChunkFeed.decodeStock(cb,BOUNDS).world()),"actual zero-initial-farm proofs missing");
            // Root seed77 has a positive first draw here; it cannot be
            // substituted for the managed world's own zero branch.
            boolean wrongSeedRefused=!settings.provesNoInitialFarm(77,AT,SavedChunkFeed.decodeStock(ca,BOUNDS).world())||
                    !settings.provesNoInitialFarm(77,AT,SavedChunkFeed.decodeStock(cb,BOUNDS).world());
            check(wrongSeedRefused,"actual stock biome did not distinguish global positive draw");
            check(ServerMain.run(new String[]{"--run-managed-world",root.toString(),B,TYPE,TYPE,"1103",assets.toString(),"2","2",jb.toString(),"query=seed,difficulty,time,gametime,slime"})==0,"actual managed local console query reopen");
            check(Arrays.equals(a,terrain(root,A))&&Arrays.equals(b,terrain(root,B)),"cold local console changed actual saved noise or work queues");
            for(var name:List.of(A,B))for(var leaf:List.of("entities","poi"))try(var files=Files.list(folder(root,name).resolve(leaf))){check(files.findAny().isEmpty(),"paused negative-farm owner invented sidecars");}
            try(var save=SavedWorldStart.open(root)){check(save.commandSeed()==77&&save.metadata().time()==0,"root seed/time changed");}
            System.out.println("managed actual own-seed Overworld FULL: seeds0/1103, two physical noise bodies / journal cut+exact cold / native query packets and 133 slime chunk vectors; retained block ticks "+codec.read(AT,ca.tag()).blocks().size()+"/"+codec.read(AT,cb.tag()).blocks().size()+" and fluids "+codec.read(AT,ca.tag()).fluids().size()+"/"+codec.read(AT,cb.tag()).fluids().size());
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
