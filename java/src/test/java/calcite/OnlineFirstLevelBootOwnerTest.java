package calcite;

import calcite.runtime.*;
import calcite.world.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/** Actual world constructor before held D2670 first writer, gated activation and source proof. */
public final class OnlineFirstLevelBootOwnerTest {
    static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    static void await(CountDownLatch latch){try{latch.await();}catch(InterruptedException stop){Thread.currentThread().interrupt();throw new IllegalStateException(stop);}}
    @FunctionalInterface interface Action{void run()throws IOException;}
    static void fenced(Action work)throws IOException{
        try{work.run();throw new AssertionError("mutating/admission owner escaped boot construction");}
        catch(IOException expected){check(expected.getMessage().contains("startup construction"),"wrong fence "+expected);}
    }
    static void run(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,boolean stale)throws Exception{
        var world=root.resolve("world");var logs=root.resolve("logs");Files.createDirectories(root);
        StockWorldInitializer.createFlat(world,assets,42);
        byte[] before=Files.readAllBytes(world.resolve("level.dat"));
        var rate=new TickRate();var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(d,e)->{},rate::runs,true);
        var releaseWriter=new CountDownLatch(1);var projected=new CountDownLatch(1);var releaseProjection=new CountDownLatch(1);
        var projection=new AtomicReference<TicketedStockWorld.MultiDimension.BootProjection>();
        factory.observeBootConstruction(snapshot->{
            projection.set(snapshot);projected.countDown();await(releaseProjection);
        });
        try(var owner=SavedWorldStart.openForReopenedStockStartup(world,logs,"boot",16L<<20,777L);
            var lane=Executors.newSingleThreadExecutor();var server=Executors.newSingleThreadExecutor()){
            lane.execute(()->await(releaseWriter));
            try{
                check(owner.enqueueStockFirstLevel(lane),"first writer accepted");
                var opening=server.submit(()->{
                    factory.prepareStartupReads(owner);
                    check(factory.canPrepareBootBeforeFirst(owner),"actual direct first writer pending");
                    var result=factory.open(owner);
                    result.bindFunctionRunner(ignored->{});
                    return result;
                });
                if(!projected.await(15,TimeUnit.SECONDS)){
                    if(opening.isDone())opening.get();throw new AssertionError("actual real world construction never overlapped held first saver");
                }
                var state=projection.get();
                check(state.dimensions().equals(List.of("minecraft:overworld","minecraft:the_end","minecraft:the_nether"))&&
                        state.hookedWorlds()==3&&state.time()==owner.metadata().time(),"actual constructed stock levels/hooks projection "+state);
                check(Arrays.equals(before,Files.readAllBytes(world.resolve("level.dat")))&&!Files.exists(logs.resolve("journal-1.bin"))&&!opening.isDone(),
                        "world is constructed while physical first writer and activation remain outstanding");
                fenced(()->owner.stockCommandStorage(world));
                fenced(()->owner.stockEntityStorage("minecraft:overworld"));
                fenced(()->owner.prepareStockClockSave());
                fenced(()->owner.checkpointStockPois());
                fenced(()->owner.close());
                if(stale){
                    // A valid replacement of the exact generator source read by
                    // the already constructed storage cannot enter live mutation.
                    var file=world.resolve("data/minecraft/world_gen_settings.dat");
                    var doc=NbtCodec.readNamed(AnvilCompression.GZIP.decompress(Files.readAllBytes(file)),NbtCodec.DEFAULT_LIMITS);
                    var fields=new LinkedHashMap<>(((CompoundTag)doc.tag()).children());
                    fields.put("fixture_changed_after_construction",new IntTag(1));
                    Files.write(file,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named(doc.name(),new CompoundTag(fields)))));
                }
                releaseWriter.countDown();releaseProjection.countDown();
                if(stale){
                    try{opening.get(15,TimeUnit.SECONDS);throw new AssertionError("stale constructed generator admitted");}
                    catch(ExecutionException expected){
                        check(expected.getCause() instanceof IOException&&expected.getCause().getMessage().contains("world_gen_settings.dat"),
                                "wrong stale source refusal "+expected.getCause());
                    }
                    fenced(()->owner.stockCommandStorage(world));
                }else{
                    var ready=opening.get(15,TimeUnit.SECONDS);
                    check(Arrays.equals(before,Files.readAllBytes(world.resolve("level.dat_old")))&&Files.exists(logs.resolve("journal-1.bin")),"first writer named before activation");
                    server.submit(()->{
                        check(ready.gameTime()==state.time(),"actual same constructed world activated");
                        check(ready.level()!=null&&owner.stockCommandStorage(world)!=null,"ordinary real owner usable after activation");
                        ready.close();return null;
                    }).get(25,TimeUnit.SECONDS);
                }
            }finally{releaseWriter.countDown();releaseProjection.countDown();}
        }
    }
    public static void main(String... args)throws Exception{
        var configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(configured);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var tmp=Files.createTempDirectory("first-stock-boot-owner");
        try{run(tmp.resolve("ok"),assets,registry,false);run(tmp.resolve("stale"),assets,registry,true);}
        finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("stock first-level boot: three real ticketed dimensions and hooks constructed while first saver held, five direct owner/lease gates, exact activation and stale generator refusal");
    }
}
