package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.runtime.StockSavedSlimeOwnerTest.eq;

/** Native CF_FLAT belongs to the installed body, not just the current rows.
 * The production block editor, physical saves and FULL holder replacement
 * distinguish exact restoration from a new flat-template admission. */
public final class StockFlatHolderReceiptTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final String DIM="minecraft:overworld";
    private static StockWorldGeneration source()throws Exception{
        var layers=new ListTag(10,List.of(new CompoundTag(Map.of("height",new IntTag(127),"block",new StringTag("minecraft:air"))),
                new CompoundTag(Map.of("height",new IntTag(1),"block",new StringTag("minecraft:stone")))));
        var generator=new CompoundTag(Map.of("type",new StringTag("minecraft:flat"),"settings",
                new CompoundTag(Map.of("layers",layers,"biome",new StringTag("minecraft:plains")))));
        var stem=new CompoundTag(Map.of("type",new StringTag(DIM),"generator",generator));
        var settings=new CompoundTag(Map.of("seed",new LongTag(155),"generate_structures",new ByteTag((byte)0),
                "dimensions",new CompoundTag(Map.of(DIM,stem))));
        return StockWorldGeneration.open(settings,DIM,SurfaceAssets.open(Path.of(System.getenv("CALCITE_TEST_SURFACE_ASSETS"))),
                null,Path.of(System.getenv("CALCITE_TEST_FEATURE_FACTS")),null);
    }
    private static final class Store implements TicketedStockChunks.Storage{
        final Path dir;final StockWorldGeneration source;int saves,loads;
        Store(Path dir,StockWorldGeneration source)throws IOException{this.dir=Files.createDirectories(dir);this.source=source;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException e){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            loads++;var doc=read(p).orElse(null);
            if(doc==null){
                var cohort=source.begin(p);while(cohort.advance()){}
                var generated=FreshStockLighting.finish(p,cohort.take().orElseThrow(),true,TICKS,0);
                write(generated.document());return Optional.of(generated.full());
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            if(!permit.get()||!Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()))throw new AssertionError("physical stale save");
            write(after);saves++;
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){
            throw new AssertionError("must load physical store");
        }
    }
    private static final class Immediate extends java.util.concurrent.AbstractExecutorService{
        public void execute(Runnable job){job.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long time,java.util.concurrent.TimeUnit unit){return false;}
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-flat-holder");
        try{
            var source=source();var store=new Store(root,source);
            try(var level=new TicketedStockLevel(2,1,store,source,new Immediate(),true,TICKS,()->0L,BOUNDS)){
                var cols=new ArrayList<ChunkPos>();
                for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
                    var at=new ChunkPos(x,z);cols.add(at);eq(level.holdPregen(at),true);
                }
                level.settleBetweenTicks();
                for(var at:cols)StockLocalBlockCommandOwnerTest.load(level,at);
                level.promoteWaitingBodies();level.settleBetweenTicks();
                eq(level.dryFlatAround(CENTER),true);
                var held=level.editable(CENTER).orElseThrow().world();long stamp=level.fullResidencyOrder(CENTER);
                var play=new LivePlayWorld(level,true,e->{});
                var at=new BlockPos(8,63,8);int stone=level.block(at).orElseThrow();eq(stone>0,true);
                // No-op leaves native template flag intact.
                play.replace(at,stone,2);eq(level.dryFlatAround(CENTER),true);
                play.replace(at,0,2);eq(level.block(at).orElseThrow(),0);eq(level.dryFlatAround(CENTER),false);
                play.replace(at,stone,2);eq(level.block(at).orElseThrow(),stone);eq(level.dryFlatAround(CENTER),false);
                eq(level.fullResidencyOrder(CENTER),stamp);eq(level.editable(CENTER).orElseThrow().world()==held,true);
                eq(store.saves>=2,true);
                // Real persisted rows are now restored. Reopening physical MCA
                // independently is not yet a replacement of this FULL owner.
                var physical=store.read(CENTER).orElseThrow();
                eq(source.matchesDryFlatGround(SavedChunkFeed.decodeStock(physical,BOUNDS).world()),true);
                eq(level.dryFlatAround(CENTER),false);
                eq(level.unholdPregen(CENTER),true);level.settleBetweenTicks();
                eq(level.fullResident(CENTER),false);
                eq(level.holdPregen(CENTER),true);level.settleBetweenTicks();
                StockLocalBlockCommandOwnerTest.load(level,CENTER);level.promoteWaitingBodies();level.settleBetweenTicks();
                eq(level.editable(CENTER).orElseThrow().world()==held,false);
                eq(level.fullResidencyOrder(CENTER)>stamp,true);
                eq(level.dryFlatAround(CENTER),true);
                eq(store.loads>=10,true);
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("physical CF_FLAT admission, no-op, two persisted edits, sticky CF_LIVE restoration, FULL withdrawal and exact MCA re-admission");
    }
}
