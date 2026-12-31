package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

/** Cross-seed native layout witness and actual generated stock FULL + physical crystal sidecar. */
public final class StockEndSpikeSeedTest {
    private static final String BIOME="minecraft:the_end";
    private static final ChunkPos CENTER=new ChunkPos(2,0);
    private static final long[] SEEDS={5L,12L,77L,0L,-1L,-42L,Long.MAX_VALUE,Long.MIN_VALUE};
    private static void check(boolean condition,String why){if(!condition)throw new AssertionError(why);}
    private static void nativeLayout()throws Exception {
        int rows=0;
        try(var src=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                StockEndSpikeSeedTest.class.getResourceAsStream("/calcite/world/native-end-spike-seeds.tsv")),StandardCharsets.US_ASCII))){
            for(long seed:SEEDS){
                var layout=EndSpikeLayout.of(seed);var spikes=layout.ordered();var tops=layout.tops();
                check(spikes.size()==10&&tops.size()==10,"native layout size");
                for(int i=0;i<10;i++){
                    var s=spikes.get(i);var t=tops.get(i);
                    var row=String.join("|",Long.toString(seed),Integer.toString(i),Integer.toString(s.x()),Integer.toString(s.z()),
                            Integer.toString(s.radius()),Integer.toString(s.height()),s.guarded()?"1":"0",
                            Integer.toString(t.x()),Integer.toString(t.z()),Integer.toString(t.radius()));
                    check(row.equals(src.readLine()),"native row "+row);
                    check(layout.atChunk(s.x()>>4,s.z()>>4).contains(s),"signed chunk index");
                    rows++;
                }
                check(layout.atChunk(1000,-1000).isEmpty(),"foreign chunk");
            }
            check(src.readLine()==null,"extra native rows");
        }
        System.out.println("Native level_spikes and spike_tops: "+rows+" ordered rows");
    }
    private static void sameGeometry(EndSpikeLayout.Spike spike,CompoundTag row){
        var f=row.children();
        check(new StringTag("minecraft:end_crystal").equals(f.get("id")),"crystal kind");
        check(new ListTag(6,List.of(new DoubleTag(spike.x()+.5),new DoubleTag(spike.height()+1),new DoubleTag(spike.z()+.5))).equals(f.get("Pos")),"seed-owned crystal position");
        check(new ByteTag((byte)1).equals(f.get("ShowBottom"))&&new ByteTag((byte)0).equals(f.get("Invulnerable"))&&
                !f.containsKey("beam_target")&&calcite.game.EntityUuids.read(f.get("UUID"))!=null,"exact stock crystal traits");
    }
    private static int rawAt(NoiseTerrain.Level level,int[] blocks,int x,int y,int z){
        return blocks[((y-level.minY())<<8)|((z&15)<<4)|(x&15)];
    }
    private static byte[] physical(Path folder,String label,StockWorldGeneration generator,EndSpikeLayout.Spike spike)throws Exception{
        var cohort=generator.begin(CENTER,List.of());
        while(cohort.advance()){}
        var columns=cohort.take().orElseThrow();
        var built=FreshStockLighting.finish(CENTER,columns,false,SavedChunkTicks.stockOwner(),0);
        check(built.entities().size()==1,"expected one stock generated crystal "+label);
        sameGeometry(spike,built.entities().getFirst());
        var doc=built.document();var terrain=doc.bytes();
        var rows=EntityChunkData.writeCurrent(CENTER,built.entities());var entity=NbtCodec.writeNamed(new Named("",rows));
        Path region=folder.resolve(label+"/region"),entities=folder.resolve(label+"/entities");
        Files.createDirectories(region);Files.createDirectories(entities);
        try(var f=AnvilRegionFile.open(region,0,0,true);var e=AnvilRegionFile.open(entities,0,0,true)){
            doc.writeTo(f,AnvilCompression.DEFLATE,71);e.write(CENTER,entity,AnvilCompression.DEFLATE,71);f.force();e.force();
        }
        try(var f=AnvilRegionFile.openReadOnly(region,0,0);var e=AnvilRegionFile.openReadOnly(entities,0,0)){
            var cold=f.read(CENTER).orElseThrow();var coldEntities=e.read(CENTER).orElseThrow();
            check(Arrays.equals(terrain,cold)&&Arrays.equals(entity,coldEntities),"cold physical FULL/entity sidecar "+label);
            var decoded=EntityChunkData.readCurrent(CENTER,(CompoundTag)NbtCodec.readNamed(coldEntities,NbtCodec.DEFAULT_LIMITS).tag());
            check(decoded.placement()==EntityChunkData.Placement.RIGHT&&decoded.diagnostics().isEmpty()&&decoded.entities().equals(built.entities()),"cold entity map");
            sameGeometry(spike,decoded.entities().getFirst());
            var saved=ChunkNbtDocument.read(cold);
            var blocks=SavedTerrainColumns.blocks(saved,generator.level());
            check(saved.status().orElseThrow().equals("minecraft:full"),"actual stock FULL");
            check(rawAt(generator.level(),blocks,spike.x(),spike.height(),spike.z())==SurfaceAssets.state("minecraft:bedrock"),"stock seed spike top");
            check(rawAt(generator.level(),blocks,spike.x(),spike.height()-1,spike.z())==SurfaceAssets.state("minecraft:obsidian"),"stock seed spike body");
        }
        var normalized=new HashMap<>(built.entities().getFirst().children());normalized.remove("UUID");
        var digest=java.security.MessageDigest.getInstance("SHA-256");
        String terrainSha=HexFormat.of().formatHex(digest.digest(terrain));
        String entitySha=HexFormat.of().formatHex(digest.digest(NbtCodec.writeNetwork(new CompoundTag(normalized))));
        System.out.println(label+" seed="+generator.seed()+", height="+spike.height()+", radius="+spike.radius()+
                ", FULL="+terrain.length+" bytes "+terrainSha+", sidecar="+entity.length+" bytes, entity without UUID "+entitySha);
        return terrain;
    }
    private static FeatureRegion region(FeatureFacts facts,SurfaceAssets surface,long seed,ChunkPos center){
        var level=new NoiseTerrain.Level(0,128);
        var flat=new FlatWorldSettings(List.of(new FlatWorldSettings.Layer(1,"minecraft:bedrock")),BIOME,List.of(),true,false);
        var chunks=new ArrayList<FeatureRegion.Chunk>();
        for(var p:FeatureDependencyPlan.window(center,1))chunks.add(new FeatureRegion.Chunk(flat.terrain(level,true)));
        return FeatureRegion.withRetainedBiomes(center.x(),center.z(),facts,chunks,seed,(x,y,z)->BIOME,surface,0,128).withSkyLight(false);
    }
    private static void reused(FeatureFacts facts,SurfaceAssets surface){
        var owner=new PlacedBlockFeature(Map.of("feature","minecraft:end_spike","placement",List.of()),facts,new CarverProviders.Bounds(0,128,0));
        for(long seed:new long[]{5L,12L,5L}){
            var w=region(facts,surface,seed,CENTER);var r=WorldgenRandom.xoroshiro(42L);
            check(owner.place(w,r,new FeatureRegion.Pos(32,0,0)),"reused owner refused");
            var row=FeatureRegion.entityTags(CENTER,w.chunk(32,0));
            check(row.size()==1,"reused owner crystal count");
            sameGeometry(EndSpikeLayout.of(seed).atChunk(2,0).getFirst(),row.getFirst());
            var predicted=WorldgenRandom.xoroshiro(42L);predicted.nextFloat();
            check(r.nextLong()==predicted.nextLong(),"world seed changed placement RNG consumption");
        }
        var w=region(facts,surface,12L,new ChunkPos(99,99));var r=WorldgenRandom.xoroshiro(42L);
        check(owner.place(w,r,new FeatureRegion.Pos(1584,0,1584))&&
                r.nextLong()==WorldgenRandom.xoroshiro(42L).nextLong(),"empty native spike chunk consumes no RNG");
        check(FeatureRegion.entityTags(new ChunkPos(99,99),w.chunk(1584,1584)).isEmpty(),"empty native spike chunk");
    }
    private static void bench(FeatureFacts facts,SurfaceAssets surface){
        var owner=new PlacedBlockFeature(Map.of("feature","minecraft:end_spike","placement",List.of()),facts,new CarverProviders.Bounds(0,128,0));
        var w=region(facts,surface,12L,new ChunkPos(99,99));var r=WorldgenRandom.xoroshiro(42L);
        var at=new FeatureRegion.Pos(1584,0,1584);
        for(int i=0;i<20000;i++)check(owner.place(w,r,at),"warm refusal");
        var bean=java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        long a=bean.getCurrentThreadAllocatedBytes(),c=bean.getCurrentThreadCpuTime(),t=System.nanoTime();
        int accepted=0;for(int i=0;i<100000;i++)if(owner.place(w,r,at))accepted++;
        long wall=System.nanoTime()-t,cpu=bean.getCurrentThreadCpuTime()-c,allocated=bean.getCurrentThreadAllocatedBytes()-a;
        check(accepted==100000&&r.nextLong()==WorldgenRandom.xoroshiro(42L).nextLong(),"empty batch RNG");
        System.out.printf(Locale.ROOT,"100000 stock off-spike placements wall_ms=%.3f cpu_ms=%.3f allocated=%d%n",wall/1e6,cpu/1e6,allocated);
    }
    public static void main(String[] args)throws Exception{
        if(args.length==0)nativeLayout();
        String f=System.getenv("CALCITE_TEST_FEATURE_FACTS"),s=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),c=System.getenv("CALCITE_TEST_CARVER_ASSETS");
        if(f==null||s==null||c==null){StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS, CALCITE_TEST_SURFACE_ASSETS, CALCITE_TEST_CARVER_ASSETS");return;}
        var surface=SurfaceAssets.open(Path.of(s));var carvers=CarverAssets.open(Path.of(c));var facts=Path.of(f);
        if(args.length==1&&args[0].equals("bench")){bench(FeatureFacts.open(facts),surface);return;}
        reused(FeatureFacts.open(facts),surface);
        var a=StockWorldGeneration.open(StockWorldInitializer.settings(5,false,false,false,null),BIOME,surface,carvers,facts,null);
        var b=StockWorldGeneration.open(StockWorldInitializer.settings(12,false,false,false,null),BIOME,surface,carvers,facts,null);
        var sa=EndSpikeLayout.of(5).atChunk(2,0).getFirst();var sb=EndSpikeLayout.of(12).atChunk(2,0).getFirst();
        check(!sa.equals(sb),"seed contrast");
        var dir=Files.createTempDirectory("seeded-end-spikes");
        try{
            var first=physical(dir,"world5",a,sa);var second=physical(dir,"world12",b,sb);
            check(!Arrays.equals(first,second),"distinct generator owners collapsed seeds");
        }finally{try(var walk=Files.walk(dir)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
