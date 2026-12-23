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
            try(var file=AnvilRegionFile.open(terrain,EARLY.regionX(),EARLY.regionZ(),true)){
                for(var at:List.of(EARLY,LATE)){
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
                    assert storage.load(EARLY).isPresent();
                    var expectedEarly=save.pendingStockPoi(WORLD,EARLY).orElseThrow();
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
                    owner.close();closed=true;
                    var expectedLate=late.get(10,TimeUnit.SECONDS);
                    assert save.pendingStockPoi(WORLD,EARLY).isEmpty();
                    assert save.pendingStockPoi(WORLD,LATE).isEmpty():"late POI repair escaped clean close";
                    try(var file=AnvilRegionFile.openReadOnly(pois,EARLY.regionX(),EARLY.regionZ())){
                        assert Arrays.equals(file.read(EARLY).orElseThrow(),NbtCodec.writeNamed(new Named("",expectedEarly)));
                        assert Arrays.equals(file.read(LATE).orElseThrow(),NbtCodec.writeNamed(new Named("",expectedLate)));
                    }
                }finally{if(!closed)owner.close();}
            }
            try(var reopened=SavedWorldStart.open(root);
                var poi=AnvilRegionFile.openReadOnly(pois,EARLY.regionX(),EARLY.regionZ());
                var file=AnvilRegionFile.openReadOnly(terrain,EARLY.regionX(),EARLY.regionZ())){
                assert reopened.metadata().name().equals("world");
                for(var at:List.of(EARLY,LATE)){
                    assert Arrays.equals(file.read(at).orElseThrow(),before.get(at));
                    var decoded=PoiChunkData.readCurrent(-4,24,read(poi,at));
                    assert decoded.diagnostics().isEmpty();
                    var section=decoded.chunk().sections().get(4);
                    assert section.valid()&&section.records().equals(List.of(new PoiChunkData.Record(
                            (at.x()<<4)+2,67,(at.z()<<4)+4,"minecraft:lodestone",0)));
                }
            }
            System.out.println("LiveStockPoiCloseFenceTest: early + late accepted stock IO repairs, worker drain, exact Anvil data and cold world reopen");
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
