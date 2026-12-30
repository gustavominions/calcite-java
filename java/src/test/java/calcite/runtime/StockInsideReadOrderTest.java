package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.world.*;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongUnaryOperator;

/** CAL-3242 original sequence on the actual physical stock flat terrain.
 * The source SHA is from the pinned native inside_told_for/ChunkReads fixture;
 * both Java scalar and optimized read paths must match it independently. */
public final class StockInsideReadOrderTest {
    static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final String SHA="aecf4b1f9f7119e62bdc9754bdd2a10b7e07f36a5f7cc4e9cb69bf3d26f3c2ae";
    static final class Immediate extends java.util.concurrent.AbstractExecutorService{
        public void execute(Runnable r){r.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,java.util.concurrent.TimeUnit u){return false;}
    }
    static StockWorldGeneration generator(boolean roof)throws Exception{
        var layers=new ArrayList<Tag>();
        layers.add(layer(1,"bedrock"));layers.add(layer(2,"dirt"));layers.add(layer(1,"grass_block"));
        if(roof){layers.add(layer(6,"air"));layers.add(layer(1,"dirt"));}
        var dim="minecraft:overworld";
        var settings=new CompoundTag(Map.of("seed",new LongTag(3242),"generate_structures",new ByteTag((byte)0),
                "dimensions",new CompoundTag(Map.of(dim,new CompoundTag(Map.of("type",new StringTag(dim),"generator",
                new CompoundTag(Map.of("type",new StringTag("minecraft:flat"),"settings",
                    new CompoundTag(Map.of("layers",new ListTag(10,layers),"biome",new StringTag("minecraft:plains")))))))))));
        return StockWorldGeneration.open(settings,dim,SurfaceAssets.open(Path.of(System.getenv("CALCITE_TEST_SURFACE_ASSETS"))),
                null,Path.of(System.getenv("CALCITE_TEST_FEATURE_FACTS")),null);
    }
    private static Tag layer(int height,String block){return new CompoundTag(Map.of("height",new IntTag(height),"block",new StringTag("minecraft:"+block)));}
    static final class Store implements TicketedStockChunks.Storage {
        final Path dir;final StockWorldGeneration gen;int loads;
        Store(Path dir,StockWorldGeneration gen)throws IOException{this.dir=Files.createDirectories(dir);this.gen=gen;}
        byte[] raw(ChunkPos at)throws IOException{try(var r=AnvilRegionFile.openReadOnly(dir,at.regionX(),at.regionZ())){return r.read(at).orElseThrow();}}
        public Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException{
            loads++;try(var r=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),true)){
                var prior=ChunkNbtDocument.readFrom(r,at);
                if(prior.isPresent())return Optional.of(new FreshStockLighting.Full(SavedChunkFeed.decodeStock(prior.get(),BOUNDS).packet(),
                        new SavedChunkTicks.Queues(List.of(),List.of()),prior.get()));
                var region=gen.begin(at);while(region.advance()){}
                var made=FreshStockLighting.finish(at,region.take().orElseThrow(),true,TICKS,0);
                made.document().writeTo(r,AnvilCompression.DEFLATE,1);
                return Optional.of(made.full());
            }
        }
        public void save(ChunkPos at,ChunkNbtDocument old,ChunkNbtDocument next,AtomicBoolean permit){throw new AssertionError("terrain edited");}
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated data,AtomicBoolean permit){throw new AssertionError("independent generation");}
    }
    static TicketedStockLevel level(Store store){return new TicketedStockLevel(4,1,store,store.gen,new Immediate(),true,TICKS,()->0L,BOUNDS);}
    static List<ChunkPos> install(TicketedStockLevel level)throws Exception{
        var cols=new ArrayList<ChunkPos>();
        for(int z=-2;z<=1;z++)for(int x=-2;x<=1;x++){
            var at=new ChunkPos(x,z);StockLocalBlockCommandOwnerTest.load(level,at);cols.add(at);
            check(level.fullResident(at),"physical FULL "+at);
        }
        return cols;
    }
    static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    static void cleanup(Path root)throws IOException{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    private static double way(WorldgenRandom.Legacy r){return r.nextDouble()*3.0-1.5;}
    private static String result(NativeResidentChunkReads c,int n){
        var sb=new StringBuilder().append(n);var slots=c.heldSlots();
        for(int i=0;i<4;i++){
            if(i>=slots.size()){sb.append(" -");continue;}
            var key=slots.get(i);check(key.held()==1,"non-FULL in physical flat run");
            sb.append(' ').append(key.key()).append(':').append(key.status());
        }
        sb.append(" |");
        for(var p:c.pendingRows())sb.append(' ').append(p.key()).append(':').append(p.level());
        return sb.toString();
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-inside-order");int loads=0;
        var digest=MessageDigest.getInstance("SHA-256");var random=new WorldgenRandom.Legacy(3242);
        try{
            var store=new Store(root.resolve("terrain"),generator(false));
            try(var level=level(store);var hold=level.holdSpawn(new ChunkPos(0,0))){
                var cols=install(level);int physicalLoads=store.loads;var images=new HashMap<ChunkPos,byte[]>();
                for(var at:cols)images.put(at,store.raw(at));
                for(int z=-1;z<=0;z++)for(int x=-1;x<=0;x++)check(level.dryFlatAround(new ChunkPos(x,z)),"actual template");
                LongUnaryOperator stamp=k->level.fullResidencyOrder(ChunkPos.unpack(k));
                for(int n=0;n<20000;n++){
                    var from=new Vec3(way(random),-50.0+way(random),way(random));boolean down=random.nextInt(2)==0;
                    var step=new Vec3(down?0:way(random),way(random),down?0:way(random));
                    var to=new Vec3(from.x()+step.x(),from.y()+step.y(),from.z()+step.z());
                    boolean asked=random.nextInt(4)!=0;
                    float w=new float[]{.25F,.98F,2.04F}[random.nextInt(3)];
                    var prefix=new NativeResidentChunkReads.Plan(stamp);var asks=new WorldgenRandom.Legacy(n);
                    for(int i=0;i<4;i++)prefix.load(new BlockPos(asks.nextInt(3)*16-32,-60,asks.nextInt(3)*16-32));
                    var fallback=new NativeResidentChunkReads.Plan(stamp);
                    if(asked)ResidentFallContact.acceptedInsideReads(from,w,w,step,new Vec3(to.x()-from.x(),to.y()-from.y(),to.z()-from.z()),-64,320,fallback);
                    else NativeInsideReads.direct(fallback,from,to,w,w,-64,320);
                    String original=null;
                    for(boolean optimized:new boolean[]{false,true}){
                        var cache=new NativeResidentChunkReads();check(cache.accept(prefix,stamp),"native initial held reads");
                        cache.drain(stamp,ignored->{});
                        if(optimized){var plan=new NativeResidentChunkReads.Plan(stamp);
                            NativeInsideReads.append(level,plan,fallback,from,to,w,w,-64,320);
                            check(cache.accept(plan,stamp),"native optimized accepted");
                        }else check(cache.accept(fallback,stamp),"native scalar accepted");
                        String row=result(cache,n);
                        if(!optimized)original=row;else check(row.equals(original),"scalar/optimized "+n+"\n"+original+"\n"+row);
                        if(optimized&&!cache.pendingRows().isEmpty())loads++;
                    }
                    if(args.length!=0)System.out.println(original);
                    digest.update((original+"\n").getBytes(StandardCharsets.US_ASCII));
                }
                check(store.loads==physicalLoads,"receipt eagerly loaded terrain");
                for(var at:cols)check(Arrays.equals(images.get(at),store.raw(at)),"physical terrain unchanged");
                // Actual Level acceptance and ordinary ticket manager once.
                var plan=new NativeResidentChunkReads.Plan(stamp);
                NativeInsideReads.direct(plan,new Vec3(-.1,-50,.1),new Vec3(.1,-50,-.1),.98F,.98F,-64,320);
                check(level.acceptResidentReads(plan),"actual level inside source");
                var pending=level.pendingResidentReadRows();check(!pending.isEmpty(),"source tickets");
                level.settleBetweenTicks();for(var p:pending)check(level.hasReadTicket(ChunkPos.unpack(p.key()),33),"actual UNKNOWN");
                level.ageTickets(true);level.ageTickets(true);for(var p:pending)check(!level.hasReadTicket(ChunkPos.unpack(p.key()),33),"actual expiry");
            }
        }finally{cleanup(root);}
        String hash=HexFormat.of().formatHex(digest.digest());
        check(loads==16391&&hash.equals(SHA),"native witness "+loads+" "+hash);
        if(args.length==0)System.out.println("20000 exact native scalar/optimized inside turns, "+loads+" UNKNOWN request turns, 16 unchanged physical FULL rows, SHA "+hash);
    }
}
