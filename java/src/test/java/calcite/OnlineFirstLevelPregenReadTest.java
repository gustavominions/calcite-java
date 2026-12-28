package calcite;

import calcite.runtime.*;
import calcite.world.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** D2670: native pregen_of is a real independent first-saver source,
 * not an early descriptor writer or ticket holder. */
public final class OnlineFirstLevelPregenReadTest {
    private static byte[] descriptor(int done)throws IOException{
        var row=new CompoundTag(Map.of("dimension",new StringTag("minecraft:overworld"),"shape",new StringTag("rectangle"),
                "pattern",new StringTag("loop"),"center_x",new DoubleTag(1920),"center_z",new DoubleTag(1672),
                "radius",new DoubleTag(136),"radius_z",new DoubleTag(0),"passed",new LongTag(done),
                "spent",new LongTag(3000),"paused",new ByteTag((byte)1)));
        return AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",new CompoundTag(Map.of("tasks",new ListTag(10,List.of(row)))))))));
    }
    private static void run(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,boolean stale,boolean missing)throws Exception{
        var world=root.resolve("world");Files.createDirectories(root);
        StockWorldInitializer.createFlat(world,assets,42);
        var path=world.resolve("data/calcite/pregen.dat");var old=descriptor(3);var changed=descriptor(7);
        if(!missing){Files.createDirectories(path.getParent());Files.write(path,old);}
        byte[] before=Files.readAllBytes(world.resolve("level.dat"));
        var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(d,e)->{},()->true,true);
        var releaseWriter=new CountDownLatch(1);var projected=new CountDownLatch(1);var releaseProjection=new CountDownLatch(1);
        factory.observeBootConstruction(snapshot->{projected.countDown();OnlineFirstLevelBootOwnerTest.await(releaseProjection);});
        try(var owner=SavedWorldStart.openForReopenedStockStartup(world,null,"pregen",0,777L);
            var lane=Executors.newSingleThreadExecutor();var server=Executors.newSingleThreadExecutor()){
            lane.execute(()->OnlineFirstLevelBootOwnerTest.await(releaseWriter));
            try{
                if(!owner.enqueueStockFirstLevel(lane))throw new AssertionError("first writer not accepted");
                var opening=server.submit(()->{
                    factory.prepareStartupReads(owner);
                    if(!factory.canPrepareBootBeforeFirst(owner))throw new AssertionError("first writer not pending");
                    var result=factory.open(owner);result.bindFunctionRunner(ignored->{});return result;
                });
                if(!projected.await(15,TimeUnit.SECONDS)){
                    if(opening.isDone())opening.get();throw new AssertionError("real boot not constructed at held cut");
                }
                if(opening.isDone()||!Arrays.equals(before,Files.readAllBytes(world.resolve("level.dat"))))
                    throw new AssertionError("early activation/write");
                OnlineFirstLevelBootOwnerTest.fenced(()->owner.stockPregenSave());
                if(stale){Files.createDirectories(path.getParent());Files.write(path,changed);}
                releaseWriter.countDown();releaseProjection.countDown();
                if(stale){
                    try{
                        var invalid=opening.get(15,TimeUnit.SECONDS);
                        server.submit(()->{invalid.close();return null;}).get(20,TimeUnit.SECONDS);
                        throw new AssertionError("changed pregen admitted after held capture");
                    }
                    catch(ExecutionException expected){
                        if(!(expected.getCause() instanceof IOException)||!expected.getCause().getMessage().contains("pregen.dat"))
                            throw new AssertionError("wrong stale refusal",expected.getCause());
                    }
                    if(!Arrays.equals(changed,Files.readAllBytes(path)))throw new AssertionError("changed descriptor overwritten");
                }else{
                    var ready=opening.get(15,TimeUnit.SECONDS);
                    if(!Arrays.equals(before,Files.readAllBytes(world.resolve("level.dat_old"))))
                        throw new AssertionError("wrong first metadata backup at activation");
                    server.submit(()->{
                        if(missing){
                            if(ready.stockPregenPending()||Files.exists(path))throw new AssertionError("empty descriptor created at activation");
                        }else{
                            if(!ready.stockPregenPending()||!ready.localStockPregen("pregen progress").getFirst().contains("3 of 18 chunks"))
                                throw new AssertionError("real paused descriptor not restored "+ready.localStockPregen("pregen progress"));
                            if(!Arrays.equals(old,Files.readAllBytes(path)))throw new AssertionError("descriptor changed at activation");
                        }
                        ready.close();return null;
                    }).get(20,TimeUnit.SECONDS);
                }
                if(stale&&!Arrays.equals(before,Files.readAllBytes(world.resolve("level.dat_old"))))
                    throw new AssertionError("wrong first metadata backup on refusal");
            }finally{releaseWriter.countDown();releaseProjection.countDown();}
        }
        if(!stale&&(missing?Files.exists(path):!Arrays.equals(old,Files.readAllBytes(path))))throw new AssertionError("paused/absent cold descriptor changed");
    }
    public static void main(String[] args)throws Exception{
        var configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(configured);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var tmp=Files.createTempDirectory("first-pregen-read");
        try{run(tmp.resolve("ok"),assets,registry,false,false);run(tmp.resolve("changed"),assets,registry,true,false);run(tmp.resolve("created"),assets,registry,true,true);run(tmp.resolve("absent"),assets,registry,false,true);}
        finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("D2670 actual non-rescue boot pregen: persisted paused task restored after first writer, changed/created physical descriptor refused, before-image unchanged");
    }
}
