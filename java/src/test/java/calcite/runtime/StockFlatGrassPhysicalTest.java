package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.runtime.StockFlatGrassNativeTest.eq;

/** Actual generated stock flat FULL, sticky edit refusal and cold re-admission. */
public final class StockFlatGrassPhysicalTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final String DIM="minecraft:overworld";
    private static final BlockPos ROOT=new BlockPos(8,63,8),TARGET=ROOT.offset(1,0,0);
    private static final int DIRT=StockFlatGrassNativeTest.DIRT;
    private record Write(BlockPos pos,int state,int flags){}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static StockWorldGeneration source(Path assets,String block,boolean lower)throws Exception{
        var pieces=new ArrayList<CompoundTag>();
        if(lower){
            pieces.add(layer(125,"air"));pieces.add(layer(1,"dirt"));pieces.add(layer(1,"air"));
        }else pieces.add(layer(127,"air"));
        pieces.add(layer(1,block));
        var layers=new ListTag(10,new ArrayList<Tag>(pieces));
        var generator=new CompoundTag(Map.of("type",new StringTag("minecraft:flat"),"settings",
                new CompoundTag(Map.of("layers",layers,"biome",new StringTag("minecraft:plains")))));
        var stem=new CompoundTag(Map.of("type",new StringTag(DIM),"generator",generator));
        var settings=new CompoundTag(Map.of("seed",new LongTag(155),"generate_structures",new ByteTag((byte)0),
                "dimensions",new CompoundTag(Map.of(DIM,stem))));
        return StockWorldGeneration.open(settings,DIM,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                null,assets.resolve("features.gz"),null);
    }
    private static CompoundTag layer(int height,String block){
        return new CompoundTag(Map.of("height",new IntTag(height),"block",new StringTag("minecraft:"+block)));
    }
    private static void hold(TicketedStockLevel level)throws Exception{
        var cols=new ArrayList<ChunkPos>();
        for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
            var pos=new ChunkPos(x,z);cols.add(pos);eq(level.holdPregen(pos),true);
        }
        level.settleBetweenTicks();
        for(var pos:cols){
            long end=System.nanoTime()+30_000_000_000L;
            while(!level.available(pos)){
                level.settleBetweenTicks();level.startWork(pos,true);level.startWork(pos,false);
                if(System.nanoTime()>end)throw new IOException("saved fixture unavailable "+pos);
                Thread.sleep(1);
            }
        }
        level.promoteWaitingBodies();level.settleBetweenTicks();
    }
    private static LiveRandomBlockTicks select(TicketedStockLevel level,LivePlayWorld world,StockFluidFacts facts)throws IOException{
        var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int limit){throw new AssertionError("unexpected drop");}
            public void event(BlockPos p,int id,int data){throw new AssertionError("unexpected event");}
            public void sound(BlockPos p,String id){throw new AssertionError("unexpected sound");}
            public void blockChanged(BlockPos p){}
        },new Random(42),1,2,false,false,true);
        return new LiveRandomBlockTicks(level,world,fluids,true);
    }
    private static List<Write> writes(StockFlatGrassNativeTest.Row row){
        var writes=new ArrayList<Write>();
        for(String line:row.trace())if(line.startsWith("W\t")){
            String[] p=line.split("\t");
            writes.add(new Write(new BlockPos(Integer.parseInt(p[1]),Integer.parseInt(p[2])+55,Integer.parseInt(p[3])),
                    Integer.parseInt(p[4]),Integer.parseInt(p[5])));
        }return writes;
    }
    private static void tick(TicketedStockLevel level,LiveRandomBlockTicks live,StockFlatGrassNativeTest.Row row,
                             List<Write> trace){
        check(level.light(ROOT.offset(0,1,0),true)>=9,"actual sky brightness");
        var random=new StockLevelRandom(row.seed());trace.clear();live.tick(ROOT,random);
        eq(row.random(),random.snapshot().seed());eq(writes(row),trace);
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
        var assets=Path.of(args[0]);var facts=StockFluidFacts.open(assets.resolve("features.gz"));
        var rows=StockFlatGrassNativeTest.rows(args.length>1?args[1]:null);
        var temp=Files.createTempDirectory("stock-flat-grass");
        int draws=0,spreads=0,cold=0,turns=0;
        try{
            for(int kind=0;kind<2;kind++){
                final int selected=kind;String block=kind==0?"grass_block":"mycelium";
                var row=rows.stream().filter(r->r.kind()==selected&&r.scene()==5&&r.wrote()).findFirst().orElseThrow();
                var flat=rows.stream().filter(r->r.kind()==selected&&r.scene()==0&&r.seed()==row.seed()).findFirst().orElseThrow();
                var source=source(assets,block,false);var store=new Store(temp.resolve(block),source);
                var trace=new ArrayList<Write>();var worldRef=new LivePlayWorld[1];
                try(var level=new TicketedStockLevel(2,1,store,source,new Immediate(),true,TICKS,()->0L,BOUNDS)){
                    hold(level);check(level.dryFlatAround(CENTER),"actual installed stock flat receipt");
                    var held=level.editable(CENTER).orElseThrow().world();
                    eq(flat.state(),held.stockUniformRow(63));
                    var world=new LivePlayWorld(level,true,e->{
                        var p=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        if(e.block()!=null)trace.add(new Write(new BlockPos(p.x(),p.y(),p.z()),e.block().stateId(),worldRef[0].updateFlags()));
                    });worldRef[0]=world;
                    var live=select(level,world,facts);
                    tick(level,live,flat,trace);turns++;draws+=12;
                    eq(level.dryFlatAround(CENTER),true);eq(store.saves,0);
                    check(world.replace(TARGET,DIRT,2).isPresent(),"real physical target edit");
                    eq(level.dryFlatAround(CENTER),false);eq(held.stockUniformRow(63),-1);
                    tick(level,live,row,trace);turns++;draws+=12;spreads+=trace.size();
                    eq(level.dryFlatAround(CENTER),false);eq(held.stockUniformRow(63),flat.state());
                    eq(world.state(TARGET).orElseThrow(),flat.state());
                    eq(source.matchesDryFlatGround(SavedChunkFeed.decodeStock(store.read(CENTER).orElseThrow(),BOUNDS).world()),true);
                    tick(level,live,flat,trace);turns++;draws+=12;
                    eq(level.dryFlatAround(CENTER),false);check(store.saves>=2,"physical restore and no-op");
                }
                try(var level=new TicketedStockLevel(2,1,store,source,new Immediate(),true,TICKS,()->0L,BOUNDS)){
                    hold(level);eq(level.dryFlatAround(CENTER),true);
                    var read=store.read(CENTER).orElseThrow();
                    var palette=read.section(3).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,
                            StockFlatGrassNativeTest.R.blockStates()).orElseThrow();
                    for(int x=0;x<16;x++)for(int z=0;z<16;z++)eq(palette.get(x,15,z),flat.state());
                    cold+=256;
                    var world=new LivePlayWorld(level,true,e->{throw new AssertionError("unexpected cold write");});
                    tick(level,select(level,world,facts),flat,trace);turns++;draws+=12;
                    eq(level.dryFlatAround(CENTER),true);
                }
            }
            // An actual pristine flat profile where the lower dirt row CAN
            // propagate must retain the scalar native attempt sequence.
            var row=rows.stream().filter(r->r.kind()==0&&r.scene()==2&&r.wrote()).findFirst().orElseThrow();
            var source=source(assets,"grass_block",true);var store=new Store(temp.resolve("lower-dirt"),source);
            try(var level=new TicketedStockLevel(2,1,store,source,new Immediate(),true,TICKS,()->0L,BOUNDS)){
                hold(level);eq(level.dryFlatAround(CENTER),true);
                eq(level.editable(CENTER).orElseThrow().world().stockUniformRow(61),DIRT);
                var trace=new ArrayList<Write>();var ref=new LivePlayWorld[1];
                var world=new LivePlayWorld(level,true,e->{
                    var p=calcite.world.BlockPos.unpack(e.block().packedPosition());
                    trace.add(new Write(new BlockPos(p.x(),p.y(),p.z()),e.block().stateId(),ref[0].updateFlags()));
                });ref[0]=world;
                tick(level,select(level,world,facts),row,trace);turns++;draws+=12;spreads+=trace.size();
                eq(level.dryFlatAround(CENTER),false);
                var coldRows=store.read(CENTER).orElseThrow().section(3).orElseThrow().palette(
                        RuntimePalette.Kind.BLOCK_STATES,StockFlatGrassNativeTest.R.blockStates()).orElseThrow();
                for(int x=0;x<16;x++)for(int z=0;z<16;z++){
                    int expected=DIRT;
                    for(var w:trace)if(w.pos.x()==x&&w.pos.y()==61&&w.pos.z()==z)expected=w.state;
                    eq(expected,coldRows.get(x,13,z));eq(row.state(),coldRows.get(x,15,z));cold+=2;
                }
            }
            System.out.println(turns+" actual selected generated dry grass/mycelium turns, "+draws+" exact RNG draws, "+spreads+
                    " physical spread writes, sticky edit refusal, positive flat-row fallback, exact cold re-admission and "+cold+" checked cold row cells");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
