package calcite;

import calcite.runtime.*;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;

public final class LiveStockPoiCloseFenceTest {
    private static final String WORLD="minecraft:overworld";
    private static final ChunkPos EARLY=new ChunkPos(80,91),LATE=new ChunkPos(81,91);

    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-close-poi-fence");
        try {
            var root=temp.resolve("world");
            StockWorldInitializer.createFlat(root,assets,42);
            var terrain=root.resolve("dimensions/minecraft/overworld/region");
            var pois=root.resolve("dimensions/minecraft/overworld/poi");
            assert Files.isDirectory(terrain):terrain;
            var before=new LinkedHashMap<ChunkPos,byte[]>();
            var early=new ArrayList<ChunkPos>();early.add(EARLY);
            for(int x=80;x<96;x++)early.add(new ChunkPos(x,90));
            var all=new ArrayList<>(early);all.add(LATE);
            try(var file=AnvilRegionFile.open(terrain,EARLY.regionX(),EARLY.regionZ(),true)){
                for(var at:all){
                    var doc=column(at);
                    doc.writeTo(file,AnvilCompression.DEFLATE,42);
                    before.put(at,doc.bytes());
                }
            }
            var published=new LiveBlockPublications();
            var factory=new OnlineWorldFactory(assets,registry,published,(dim,edit)->{},()->true,true);
            try(var save=SavedWorldStart.open(root)){
                var owner=factory.open(save);
                boolean closed=false;
                try{
                    // Use the actual owner storage and executor. Release an accepted
                    // halo read at the shutdown transition, after the early POI pass.
                    // Reflection is test-only coordination; the saved data and read
                    // are the production paths, not substituted test implementations.
                    var chunkOwner=field(owner.level(WORLD),"chunks");
                    var storage=(TicketedStockChunks.Storage)field(chunkOwner,"storage");
                    var workers=(ExecutorService)field(chunkOwner,"workers");
                    var expectedEarly=new LinkedHashMap<ChunkPos,CompoundTag>();
                    for(var at:early){
                        assert storage.load(at).isPresent();
                        expectedEarly.put(at,save.pendingStockPoi(WORLD,at).orElseThrow());
                    }
                    assert save.pendingStockPoi(WORLD,LATE).isEmpty();
                    var started=new CountDownLatch(1);
                    var late=workers.submit(()->{
                        started.countDown();
                        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                        while(!workers.isShutdown()){
                            if(System.nanoTime()>=deadline)throw new IOException("worker never reached close");
                            Thread.sleep(1);
                        }
                        assert storage.load(LATE).isPresent();
                        return save.pendingStockPoi(WORLD,LATE).orElseThrow();
                    });
                    assert started.await(10,TimeUnit.SECONDS);
                    var observed=new java.util.concurrent.atomic.AtomicInteger();
                    var invalid=new java.util.concurrent.atomic.AtomicBoolean();
                    var done=new java.util.concurrent.atomic.AtomicBoolean();
                    var watching=new CountDownLatch(1);
                    var observer=Thread.ofPlatform().start(()->{
                        watching.countDown();
                        while(!done.get()){
                            var waiting=save.poiWait();
                            if(waiting!=null){
                                if(!waiting.dimension().equals(WORLD)||waiting.remaining()<1||waiting.remaining()>early.size())invalid.set(true);
                                observed.accumulateAndGet(waiting.remaining(),Math::max);
                            }
                            Thread.onSpinWait();
                        }
                    });
                    try{
                        assert watching.await(5,TimeUnit.SECONDS);
                        owner.close();closed=true;
                    }finally{done.set(true);observer.join();}
                    assert !invalid.get()&&observed.get()>1:"actual active POI batch not observed "+observed.get();
                    assert save.poiWait()==null:"retired POI wait remains";
                    var expectedLate=late.get(10,TimeUnit.SECONDS);
                    for(var at:early)assert save.pendingStockPoi(WORLD,at).isEmpty();
                    assert save.pendingStockPoi(WORLD,LATE).isEmpty():"late POI repair escaped clean close";
                    try(var file=AnvilRegionFile.openReadOnly(pois,EARLY.regionX(),EARLY.regionZ())){
                        for(var at:early)assert Arrays.equals(file.read(at).orElseThrow(),NbtCodec.writeNamed(new Named("",expectedEarly.get(at))));
                        assert Arrays.equals(file.read(LATE).orElseThrow(),NbtCodec.writeNamed(new Named("",expectedLate)));
                    }
                }finally{if(!closed)owner.close();}
            }
            try(var reopened=SavedWorldStart.open(root);
                var poi=AnvilRegionFile.openReadOnly(pois,EARLY.regionX(),EARLY.regionZ());
                var file=AnvilRegionFile.openReadOnly(terrain,EARLY.regionX(),EARLY.regionZ())){
                assert reopened.metadata().name().equals("world");
                for(var at:all){
                    assert Arrays.equals(file.read(at).orElseThrow(),before.get(at));
                    var decoded=PoiChunkData.readCurrent(-4,24,read(poi,at));
                    assert decoded.diagnostics().isEmpty();
                    var section=decoded.chunk().sections().get(4);
                    assert section.valid()&&section.records().equals(List.of(new PoiChunkData.Record(
                            (at.x()<<4)+2,67,(at.z()<<4)+4,"minecraft:lodestone",0)));
                }
            }
            System.out.println("LiveStockPoiCloseFenceTest: 17 early + late accepted stock IO repairs, active lock-free POI batch diagnostic, worker drain, exact Anvil data and cold reopen");
        } finally{
            try(var files=Files.walk(temp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}
        }
    }

    private static ChunkNbtDocument column(ChunkPos at)throws Exception{
        var states=VanillaWorldRegistries.v26_4_1().blockStates();
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
        palette.set(2,3,4,states.decode(new StringTag("minecraft:lodestone")));
        var body=ChunkNbtDocument.createFull(at,-4).withSection(ChunkSectionNbt.create(4)
                .withPalette(RuntimePalette.Kind.BLOCK_STATES,states,palette));
        var fields=new LinkedHashMap<>(body.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        return body.withTag(new CompoundTag(fields));
    }
    private static Object field(Object target,String name)throws Exception{
        var f=target.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(target);
    }
    private static CompoundTag read(AnvilRegionFile file,ChunkPos at)throws IOException{
        return (CompoundTag)NbtCodec.readNamed(file.read(at).orElseThrow(),NbtCodec.DEFAULT_LIMITS).tag();
    }
}
