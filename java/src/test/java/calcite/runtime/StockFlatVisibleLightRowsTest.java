package calcite.runtime;

import calcite.wire.NbtCodec.StringTag;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** CAL-1820 actual level-global row fast lane: exact visible matching,
 * publication invalidation, mixed fallback, signed coordinates and cold saves. */
public final class StockFlatVisibleLightRowsTest {
    private static final String DIM="minecraft:overworld";
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(-20,-20),MIXED=new ChunkPos(80,80),REHELD=new ChunkPos(100,100);
    private static final int GLOW=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:glowstone"));
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean v,String why){if(!v)throw new AssertionError(why);}
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long time,TimeUnit unit){return false;}
    }
    private static StockWorldGeneration generator(SavedWorldStart owner,Path assets)throws Exception{
        var gen=owner.stockGeneration(DIM,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
        check(gen.ownsUniformFlatLight(),"actual stock flat template");
        return gen;
    }
    private static void write(Path folder,ChunkNbtDocument doc)throws Exception{
        var at=doc.position();try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
            doc.writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    private static byte[] raw(Path folder,ChunkPos at)throws Exception{
        try(var file=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return file.read(at).orElseThrow();}
    }
    private static List<ChunkPos> mainColumns(){
        var out=new ArrayList<ChunkPos>();
        for(int z=CENTER.z()-1;z<=CENTER.z()+1;z++)for(int x=CENTER.x()-1;x<=CENTER.x()+1;x++)out.add(new ChunkPos(x,z));
        return List.copyOf(out);
    }
    private static Map<ChunkPos,FreshStockDecoration.Column> drain(StockWorldGeneration.Cohort c){
        while(c.advance()){}return c.take().orElseThrow();
    }
    private static Map<ChunkPos,byte[]> seed(Path root,Path assets)throws Exception{
        var all=new ArrayList<>(mainColumns());all.add(MIXED);all.add(REHELD);
        var folder=root.resolve("dimensions/minecraft/overworld/region");
        var expected=new LinkedHashMap<ChunkPos,byte[]>();
        try(var owner=SavedWorldStart.open(root)){
            var gen=generator(owner,assets);
            for(var at:all){
                var terrain=drain(gen.begin(at));
                if(at.equals(MIXED))terrain.get(at).terrain().column().setBlock(8,-45,8,GLOW);
                var doc=FreshStockLighting.finish(at,terrain,true,TICKS,0).document();
                write(folder,doc);expected.put(at,raw(folder,at));
            }
        }
        return Map.copyOf(expected);
    }
    private static calcite.world.BlockPos at(ChunkPos p,int x,int y,int z){
        return new calcite.world.BlockPos((p.x()<<4)+x,y,(p.z()<<4)+z);
    }
    private static calcite.game.BlockPos game(calcite.world.BlockPos p){
        return new calcite.game.BlockPos(p.x(),p.y(),p.z());
    }
    private static long compare(TicketedStockLevel level,LiveChunkLighting baseline,List<ChunkPos> positions,boolean all){
        long queries=0;
        for(var column:positions)for(int y=-64;y<320;y+=all?1:3)
            for(int z=0;z<16;z+=all?1:5)for(int x=0;x<16;x+=all?1:5){
                var pos=at(column,x,y,z);
                for(boolean sky:new boolean[]{false,true}){
                    eq(level.light(game(pos),sky),baseline.lightValue(sky,pos));queries++;
                }
            }
        return queries;
    }
    private static void packetEqual(TicketedStockLevel level,LiveChunkLighting baseline,Collection<ChunkPos> positions)throws Exception{
        for(var at:positions)check(Arrays.equals(level.lighting().packet(at).orElseThrow().encode(),
                baseline.packet(at).orElseThrow().encode()),"changed packet "+at);
    }
    private static long time(LiveChunkLighting owner,calcite.world.BlockPos[] positions,int rounds){
        long sum=0,start=System.nanoTime();
        for(int r=0;r<rounds;r++)for(var p:positions)sum+=owner.lightValue(true,p)+owner.lightValue(false,p);
        consumed=sum;
        return System.nanoTime()-start;
    }
    private static volatile long consumed;
    private static void bench(LiveChunkLighting candidate,LiveChunkLighting baseline){
        var pts=new calcite.world.BlockPos[8192];var random=new Random(1820);
        for(int i=0;i<pts.length;i++)pts[i]=at(CENTER,random.nextInt(16),random.nextInt(384)-64,random.nextInt(16));
        for(int i=0;i<3;i++){time(baseline,pts,24);time(candidate,pts,24);}
        var a=new long[5];var b=new long[5];
        for(int i=0;i<a.length;i++){
            if((i&1)==0){a[i]=time(baseline,pts,32);long sum=consumed;b[i]=time(candidate,pts,32);eq(consumed,sum);}
            else{b[i]=time(candidate,pts,32);long sum=consumed;a[i]=time(baseline,pts,32);eq(consumed,sum);}
        }
        Arrays.sort(a);Arrays.sort(b);
        System.out.printf(Locale.ROOT,"524288 identical visible light queries/pair; baseline %.3f ms, native-row candidate %.3f ms median, %.2fx scoped\n",
                a[2]/1e6,b[2]/1e6,(double)a[2]/b[2]);
    }
    private static void scene(Path root,Path assets,Map<ChunkPos,byte[]> before)throws Exception{
        var folder=root.resolve("dimensions/minecraft/overworld/region");
        var positions=new ArrayList<>(mainColumns());positions.add(MIXED);positions.add(REHELD);
        long queries=0;
        try(var owner=SavedWorldStart.open(root)){
            // New generator owner, so the exact canonical flat light is
            // privately settled at most once even when all chunks already exist.
            var gen=generator(owner,assets);
            var storage=owner.openStockChunkStorage(DIM,gen.settings(),TICKS,FreshStockLighting::project);
            try(var level=new TicketedStockLevel(1,1,storage,gen,new Immediate(),true,TICKS,()->0L,BOUNDS);
                var hold=level.holdSpawn(CENTER)){
                check(level.holdPregen(MIXED)&&level.holdPregen(REHELD),"independent held controls");
                var baseline=new LiveChunkLighting(BOUNDS);
                var input=new ArrayList<SavedChunkFeed.LoadedChunk>();
                for(var at:positions){
                    StockLocalBlockCommandOwnerTest.load(level,at);
                    input.add(SavedChunkFeed.decodeStockForLighting(ChunkNbtDocument.read(before.get(at)),BOUNDS));
                }
                baseline.arriveAll(input);baseline.finishStep();
                queries+=compare(level,baseline,List.of(CENTER),true);
                queries+=compare(level,baseline,positions,false);
                var lighting=level.lighting();
                check(lighting.uniformFlatRowsCached(CENTER)&&lighting.uniformFlatRowsCached(REHELD)
                        &&!lighting.uniformFlatRowsCached(MIXED),"actual canonical vs mixed row flags");
                long proofs=lighting.uniformFlatRowsProofs();
                queries+=compare(level,baseline,List.of(CENTER,REHELD,MIXED),false);
                eq(lighting.uniformFlatRowsProofs(),proofs); // no new row scan per query
                packetEqual(level,baseline,positions);
                for(var at:positions)check(Arrays.equals(before.get(at),raw(folder,at)),"read-only row proof wrote "+at);
                bench(lighting,baseline);

                // Cross-column actual emitted light changes the visible row
                // match, not just the edited column's own terrain.
                var right=new ChunkPos(CENTER.x()+1,CENTER.z());
                var glow=at(CENTER,15,-45,8);
                var live=new LivePlayWorld(level,true,e->{});
                check(live.replace(game(glow),GLOW).isPresent(),"actual luminous edit");
                check(baseline.replace(glow,GLOW).isPresent(),"independent visible edit");
                check(!lighting.uniformFlatRowsCached(CENTER)&&!lighting.uniformFlatRowsCached(right),"publication did not revoke both columns");
                queries+=compare(level,baseline,positions,false);
                check(!lighting.uniformFlatRowsCached(CENTER)&&!lighting.uniformFlatRowsCached(right),"mixed light accepted as template");
                check(level.light(game(glow),false)==15&&level.light(game(at(right,0,-45,8)),false)==14,"actual emitted cross edge");
                packetEqual(level,baseline,positions);
                var changed=storage.load(CENTER).orElseThrow().document();
                check(!Arrays.equals(before.get(CENTER),changed.bytes()),"actual visible edit not persisted");
                check(live.replace(game(glow),0).isPresent(),"actual source removal");
                check(baseline.replace(glow,0).isPresent(),"independent source removal");
                queries+=compare(level,baseline,positions,false);
                check(lighting.uniformFlatRowsCached(CENTER)&&lighting.uniformFlatRowsCached(right),"recovered light never reclassified");
                packetEqual(level,baseline,positions);

                // Retire the exact owner, not the native template. An absent
                // chunk observes the old fallback; a cold rehold proves anew.
                check(level.unholdPregen(REHELD),"release independent holder");
                level.settleBetweenTicks();level.startWork(REHELD,false);level.settleBetweenTicks();
                check(!level.fullResident(REHELD)&&!lighting.uniformFlatRowsCached(REHELD),"withdrawn row proof retained");
                eq(level.light(game(at(REHELD,3,-63,5)),true),15);
                check(level.holdPregen(REHELD),"new independent holder");
                StockLocalBlockCommandOwnerTest.load(level,REHELD);
                long oldProofs=lighting.uniformFlatRowsProofs();
                queries+=compare(level,baseline,List.of(REHELD),false);
                check(lighting.uniformFlatRowsCached(REHELD)&&lighting.uniformFlatRowsProofs()>oldProofs,"new holder reused stale proof");
            }
        }
        try(var owner=SavedWorldStart.open(root)){
            var gen=generator(owner,assets);var storage=owner.openStockChunkStorage(DIM,gen.settings(),TICKS,FreshStockLighting::project);
            var recovered=storage.load(CENTER).orElseThrow().document();
            check(SavedChunkFeed.decodeStock(recovered,BOUNDS).world().block(15,-45,8)==0,"cold source did not clear");
            check(Arrays.equals(before.get(REHELD),raw(folder,REHELD)),"read/retire changed independent physical body");
        }
        // Native Level.light_at: a dimension without sky never gets the
        // ordinary missing-column 15 fallback.
        eq(new LiveChunkLighting(new SavedChunkFeed.Dimension(0,16,false)).lightValue(true,new calcite.world.BlockPos(0,64,0)),0);
        System.out.println("native flat level: "+queries+" exact visible reads; actual shared rows, mixed/cross-edge fallback, removal/rehold/cold and exact packets");
    }
    public static void main(String... args)throws Exception{
        String configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(configured);var temp=Files.createTempDirectory("stock-flat-visible-light");
        try{var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);scene(root,assets,seed(root,assets));}
        finally{try(var files=Files.walk(temp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
