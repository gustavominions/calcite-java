package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import calcite.world.FeatureRegion.Pos;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;
import java.lang.management.ManagementFactory;

/** Actual native Grow ordered trunk/foliage inputs, detached feature results and physical FULL. */
public final class StockTreeGrowListsTest {
    private static final List<String> TREES=List.of("acacia","azalea_tree","birch","dark_oak","fancy_oak","jungle_bush","jungle_tree_no_vine","oak","pine","spruce");
    private static final String BIOME="minecraft:forest";
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,64),WORLD_LEVEL=new NoiseTerrain.Level(-64,384);
    private static final ChunkSectionNbt.Registry BIOMES=VanillaWorldRegistries.v26_4_1().biomes();
    private static final FlatWorldSettings FLOOR=new FlatWorldSettings(List.of(new FlatWorldSettings.Layer(1,"minecraft:bedrock"),
            new FlatWorldSettings.Layer(7,"minecraft:dirt"),new FlatWorldSettings.Layer(1,"minecraft:grass_block")),BIOME,List.of(),true,false);
    private record Assets(Path root,FeatureFacts facts,SurfaceAssets surface){}
    private record Scene(FeatureRegion world,List<FeatureRegion.Chunk> bodies){}
    private record Result(Scene scene,byte[] state,byte[] marks){}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static String hex(byte[] bytes){return HexFormat.of().formatHex(bytes);}
    private static byte[] sha(byte[] bytes)throws Exception{return MessageDigest.getInstance("SHA-256").digest(bytes);}
    private static void word(MessageDigest d,int v){d.update((byte)v);d.update((byte)(v>>>8));d.update((byte)(v>>>16));d.update((byte)(v>>>24));}
    private static void track(MessageDigest d,List<Pos> rows){word(d,rows.size());for(var p:rows){word(d,p.x());word(d,p.y());word(d,p.z());}}
    private static Assets assets()throws IOException{
        Path root=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        return new Assets(root,FeatureFacts.open(root.resolve("features.gz")),SurfaceAssets.open(root.resolve("surface.json.gz")));
    }
    private static TreeDecoration tree(Assets assets,String name){
        var p=new FeatureProviders(assets.facts,new FeaturePredicates(assets.facts,new CarverProviders.Bounds(0,64,0)));
        return new TreeDecoration(SurfaceAssets.map(assets.facts.definition("feature","minecraft:"+name)),p,assets.facts,()->null);
    }
    private static Scene scene(Assets assets,long seed,boolean blocked){
        var bodies=new ArrayList<FeatureRegion.Chunk>();
        for(int i=0;i<9;i++){
            var terrain=FLOOR.terrain(LEVEL,true);
            if(blocked&&i==4){int[] states=terrain.copyBlocks(),floor=new int[256],surface=new int[256];terrain.copyGenerationHeights(floor,surface);
                states[10*256+8*16+8]=SurfaceAssets.state("minecraft:stone");
                terrain=new NoiseTerrain.Chunk(LEVEL,states,floor,surface,Collections.nCopies(4,List.<Integer>of()));}
            bodies.add(new FeatureRegion.Chunk(terrain));
        }
        return new Scene(FeatureRegion.withRetainedBiomes(0,0,assets.facts,bodies,seed,(x,y,z)->BIOME,assets.surface,0,64),bodies);
    }
    private static Result digest(Scene scene)throws Exception{
        var states=MessageDigest.getInstance("SHA-256");var marks=MessageDigest.getInstance("SHA-256");
        for(var c:scene.bodies){
            for(int state:c.blocks)word(states,state);
            for(var section:c.post){word(marks,section.size());for(int m:section)word(marks,m);}
            for(var queue:List.of(c.blocksScheduled,c.fluidsScheduled)){word(marks,queue.size());for(var t:queue.values()){
                word(marks,t.kind());word(marks,t.pos().x());word(marks,t.pos().y());word(marks,t.pos().z());word(marks,t.priority());}}
        }
        return new Result(scene,states.digest(),marks.digest());
    }
    private static void trackerControl(){
        var trunks=new TreeGrowPositions.Trunks();var expected=new ArrayList<Pos>();
        for(int i=0;i<33;i++){
            var p=new Pos(i%7,i/7,-i);check(trunks.add(p),"unique first native trunk");expected.add(p);
            check(!trunks.add(p)&&!trunks.add(expected.getFirst()),"repeat trunk membership at "+i);
        }
        check(new ArrayList<>(trunks).equals(expected),"native trunk list order through promotion");
        var old=new HashSet<Pos>();old.addAll(expected);
        check(new ArrayList<>(TreeGrowPositions.legacySet(trunks)).equals(new ArrayList<>(old)),"oversized shape original set iteration");
    }
    private static byte[] nativeRaw(Path folder,String kind)throws IOException{
        if(folder!=null)return Files.readAllBytes(folder.resolve(kind).resolve("raw.nbt"));
        try(var in=new GZIPInputStream(Objects.requireNonNull(StockTreeGrowListsTest.class.getResourceAsStream("/calcite/world/stock-tree-grow-"+kind+"-native.nbt.gz")))){return in.readAllBytes();}
    }
    private static void nativeCold(Path folder,String kind,ChunkPos at,byte[] raw)throws IOException{
        if(folder!=null)try(var r=AnvilRegionFile.openReadOnly(folder.resolve(kind).resolve("region"),at.regionX(),at.regionZ())){
            check(Arrays.equals(raw,r.read(at).orElseThrow()),"native actual cold FULL "+kind);
        }
    }
    private static void physical(Assets assets,Scene scene,String kind,Path folder,byte[] raw)throws Exception{
        var nativeDoc=ChunkNbtDocument.read(raw);var at=new ChunkPos(0,0);nativeCold(folder,kind,at,raw);
        check(nativeDoc.status().orElseThrow().equals("minecraft:full"),"native FULL tree status");
        var quart=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,BIOMES.size(),BIOMES.decode(new StringTag(BIOME)));
        var all=Collections.nCopies(4,quart);var columns=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
        var positions=FeatureDependencyPlan.window(at,1);
        for(int i=0;i<positions.size();i++){
            var pos=positions.get(i);var neighbors=new HashMap<ChunkPos,List<RuntimePalette>>();for(var each:FeatureDependencyPlan.window(pos,1))neighbors.put(each,all);
            var prepared=FeatureRegion.handoffPrepared(pos,scene.bodies.get(i),42,neighbors);
            columns.put(pos,new FreshStockDecoration.Column(prepared.terrain(),prepared.ticks()));
        }
        var full=FreshStockLighting.finishStorage(at,columns,true,SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock());
        Path disk=Files.createTempDirectory("stock-grow-tree-");
        try{
            try(var f=AnvilRegionFile.open(disk,0,0,true)){full.document().writeTo(f,AnvilCompression.DEFLATE,1);}
            try(var f=AnvilRegionFile.openReadOnly(disk,0,0)){
                byte[] java=f.read(at).orElseThrow();var doc=ChunkNbtDocument.read(java);
                check(Arrays.equals(java,full.document().bytes()),"actual Java physical tree "+kind);
                compareNative(nativeDoc,doc,LEVEL,kind);
                if(folder!=null)Files.write(folder.resolve(kind).resolve("java.nbt"),java);
                System.out.printf("%s physical FULL: %d exact block/biome cells each, native %d Java %d raw bytes, distinct lighting stages%n",kind,LEVEL.height()*256,raw.length,java.length);
            }
        }finally{try(var files=Files.walk(disk)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static int compareNative(ChunkNbtDocument n,ChunkNbtDocument j,NoiseTerrain.Level level,String label){
        var np=SavedTerrainColumns.blocks(n,level);var jp=SavedTerrainColumns.blocks(j,level);
        if(!Arrays.equals(np,jp)){
            int count=0,first=-1;for(int i=0;i<np.length;i++)if(np[i]!=jp[i]){count++;if(first<0)first=i;}
            throw new AssertionError(label+" native block mismatch "+count+" first "+first+" "+np[first]+"/"+jp[first]);
        }
        int leaves=0;
        for(int state:np){String block=FeatureFacts.block(state);if(block.endsWith("_leaves"))leaves++;}
        for(int sy=level.minY()>>4;sy<level.topExclusive()>>4;sy++){
            var nb=n.section(sy).orElseThrow().palette(RuntimePalette.Kind.BIOMES,BIOMES).orElseThrow();
            var jb=j.section(sy).orElseThrow().palette(RuntimePalette.Kind.BIOMES,BIOMES).orElseThrow();
            for(int i=0;i<4096;i++)check(nb.get(i)==jb.get(i),"native biome "+label+" "+sy+"/"+i);
        }
        return leaves;
    }
    private static void natural(Assets assets,Path folder,byte[] raw)throws Exception{
        var at=new ChunkPos(8,-18);var nd=ChunkNbtDocument.read(raw);nativeCold(folder,"taiga",at,raw);
        check(nd.position().equals(at)&&nd.status().orElseThrow().equals("minecraft:full"),"actual natural taiga FULL");
        Path jar=assets.root.resolve("server-26.4.1.jar");
        var gen=StockWorldGeneration.open(StockWorldInitializer.settings(-47,false,false,false,null),"minecraft:overworld",assets.surface,
                CarverAssets.open(assets.root.resolve("carvers.json.gz")),assets.root.resolve("features.gz"),new StockWorldGeneration.Structures(
                        StructureAssets.open(assets.root.resolve("structures.json.gz"),jar),JigsawPools.openStock(jar),StockStructureTemplates.open(jar)));
        var cohort=gen.begin(at);while(cohort.advance()){}
        var full=FreshStockLighting.finishStorage(at,cohort.take().orElseThrow(),gen.sky(),SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock());
        Path disk=Files.createTempDirectory("stock-grow-taiga-");
        try{
            try(var f=AnvilRegionFile.open(disk,at.regionX(),at.regionZ(),true)){full.document().writeTo(f,AnvilCompression.DEFLATE,1);}
            try(var f=AnvilRegionFile.openReadOnly(disk,at.regionX(),at.regionZ())){
                byte[] java=f.read(at).orElseThrow();var jd=ChunkNbtDocument.read(java);
                check(Arrays.equals(java,full.document().bytes()),"actual Java natural taiga cold FULL");
                int leaves=compareNative(nd,jd,WORLD_LEVEL,"actual taiga");check(leaves>0,"actual native natural tree positive");
                if(folder!=null)Files.write(folder.resolve("taiga/java.nbt"),java);
                System.out.println("actual natural taiga FULL: 98304 exact states/biomes each, "+leaves+" leaf cells, native "+raw.length+" Java "+java.length+" raw bytes, distinct lighting stages");
            }
        }finally{try(var paths=Files.walk(disk)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void verify(BufferedReader input,Path folder,boolean generateFull)throws Exception{
        var assets=assets();trackerControl();
        var inline=new LinkedHashMap<>(SurfaceAssets.map(assets.facts.definition("feature","minecraft:oak")));
        check(!assets.facts.ownsStockConfiguredFeature(inline),"equal inline tree must stay on its old owner");
        var predicates=new FeaturePredicates(assets.facts,new CarverProviders.Bounds(0,64,0));
        var detached=new TreeDecoration(inline,new FeatureProviders(assets.facts,predicates),assets.facts,()->null);
        var inlineRows=new TreeDecoration.RecordedGrowth[1];var control=scene(assets,42,false);
        check(detached.place(control.world,WorldgenRandom.xoroshiro(42),new Pos(8,9,8),rows->inlineRows[0]=rows)
                &&inlineRows[0]!=null&&!inlineRows[0].lists(),"equal inline tree retains original set semantics");
        int cases=0,positive=0,negative=0,duplicates=0,trunks=0,leaves=0,physical=0;
        var byName=new HashMap<String,TreeDecoration>();var scenes=new HashMap<String,Scene>();
        for(String line;(line=input.readLine())!=null;){
            String[] f=line.split("\\|",-1);
            if(f[0].equals("tree")){
                String name=f[1];int mode=Integer.parseInt(f[2]);long seed=Long.parseLong(f[3]);boolean placed=f[4].equals("1");
                var scene=scene(assets,seed,mode==2);var rng=WorldgenRandom.xoroshiro(seed);
                var tree=byName.computeIfAbsent(name,key->tree(assets,key));var recorded=new TreeDecoration.RecordedGrowth[1];
                boolean actual=tree.place(scene.world,rng,new Pos(mode==1?15:8,9,mode==1?0:8),rows->recorded[0]=rows);
                long tail=rng.nextLong();check(actual==placed&&tail==Long.parseLong(f[5]),"native placement/RNG "+name+"/"+mode+" actual "+actual+" "+tail+" expected "+placed+" "+f[5]);
                var rows=recorded[0];var t=rows==null?List.<Pos>of():rows.trunks();var l=rows==null?List.<Pos>of():rows.foliage();
                if(rows!=null)check(rows.lists(),"actual stock tree did not take native list owner");
                int duplicate=l.size()-new HashSet<>(l).size();
                var track=MessageDigest.getInstance("SHA-256");track(track,t);track(track,l);
                check(t.size()==Integer.parseInt(f[6])&&l.size()==Integer.parseInt(f[7])&&duplicate==Integer.parseInt(f[8])&&hex(track.digest()).equals(f[9]),
                        "native actual trunk/foliage order "+name+"/"+mode+" got "+t.size()+"/"+l.size()+"/"+duplicate+" expected "+f[6]+"/"+f[7]+"/"+f[8]);
                var body=digest(scene);check(hex(body.state).equals(f[10])&&hex(body.marks).equals(f[11]),"native full region state/mark/queue "+name+"/"+mode+" actual "+hex(body.state)+"/"+hex(body.marks));
                cases++;if(placed)positive++;else negative++;trunks+=t.size();leaves+=l.size();duplicates+=duplicate;
                if(placed&&mode==0)scenes.put(name,scene);continue;
            }
            if(f[0].equals("physical")){
                byte[] raw=nativeRaw(folder,f[1]);check(raw.length==Integer.parseInt(f[2])&&hex(sha(raw)).equals(f[3]),"native physical fixture hash "+f[1]);
                physical(assets,Objects.requireNonNull(scenes.remove(f[1])),f[1],folder,raw);physical++;continue;
            }
            if(f[0].equals("full")){
                if(generateFull){byte[] raw=nativeRaw(folder,"taiga");check(raw.length==Integer.parseInt(f[3])&&hex(sha(raw)).equals(f[4]),"native natural fixture hash");natural(assets,folder,raw);}continue;
            }
            throw new IOException("unexpected native fixture row "+line);
        }
        check(cases==23&&positive==20&&negative==3&&trunks==203&&leaves==1686&&duplicates==375&&physical==3,"native ordered tree fixture coverage");
        System.out.printf("%d actual native placements (%d positive/%d negative), %d unique trunk/%d foliage rows incl %d duplicates, %d exact region block cells, %d cold tree FULL centers%n",cases,positive,negative,trunks,leaves,duplicates,cases*9*16384,physical);
    }
    private static long[] benchSample(Assets assets,List<PlacedBlockFeature> features)throws Exception{
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();long wall=0,cpu=0,alloc=0,hash=0;
        for(int i=0;i<features.size();i++)for(long seed:new long[]{42,-47,81251}){
            var scene=scene(assets,seed,false);var rng=WorldgenRandom.xoroshiro(seed);
            long a=bean.getCurrentThreadAllocatedBytes(),c=bean.getCurrentThreadCpuTime(),t=System.nanoTime();
            boolean result=features.get(i).place(scene.world,rng,new Pos(8,9,8));
            wall+=System.nanoTime()-t;cpu+=bean.getCurrentThreadCpuTime()-c;alloc+=bean.getCurrentThreadAllocatedBytes()-a;
            hash=hash*31+(result?1:0);hash=hash*31+rng.nextLong();
            for(var body:scene.bodies){hash=hash*31+Arrays.hashCode(body.blocks);hash=hash*31+body.post.hashCode();hash=hash*31+body.blocksScheduled.values().hashCode();hash=hash*31+body.fluidsScheduled.values().hashCode();}
        }
        return new long[]{wall,cpu,alloc,hash};
    }
    public static final class PairSession {
        private final Assets assets=assets();private final List<PlacedBlockFeature> features=new ArrayList<>();
        public PairSession()throws Exception {
            for(String name:TREES)features.add(new PlacedBlockFeature(Map.of("feature","minecraft:"+name,"placement",List.of()),assets.facts,new CarverProviders.Bounds(0,64,0)));
        }
        public long[] sample()throws Exception{return benchSample(assets,features);}
    }
    private static void bench()throws Exception{
        var session=new PairSession();for(int i=0;i<4;i++)session.sample();
        for(int i=0;i<5;i++){var m=session.sample();System.out.printf(Locale.ROOT,"%.3f\t%.3f\t%d\t%016x%n",m[0]/1e6,m[1]/1e6,m[2],m[3]);}
    }
    public static void main(String[] args)throws Exception{
        if(System.getenv("CALCITE_TEST_PLAY_ASSETS")==null){StandaloneSkip.missing("pinned stock play assets");return;}
        if(args.length==1&&args[0].equals("bench")){bench();return;}
        Path folder=args.length>0&&!args[0].equals("full")?Path.of(args[0]):null;
        byte[] raw;if(folder!=null)raw=Files.readAllBytes(folder.resolveSibling("native.log"));else try(var in=new GZIPInputStream(Objects.requireNonNull(StockTreeGrowListsTest.class.getResourceAsStream("/calcite/world/stock-tree-grow-native.tsv.gz")))){raw=in.readAllBytes();}
        check(raw.length==5967&&hex(sha(raw)).equals("559bd08b4f89ea54033db88bb71dd144802ba669b4ea503a66dcbf78c4031efe"),"exact native grow fixture identity");
        try(var in=new BufferedReader(new InputStreamReader(new ByteArrayInputStream(raw),java.nio.charset.StandardCharsets.US_ASCII))){verify(in,folder,args.length>0&&args[args.length-1].equals("full"));}
    }
}
