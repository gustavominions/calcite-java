package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.FeatureRegion.Pos;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Actual native trim/reach, raw-vs-section state reads, ordered setters and physical saves. */
public final class StockNarrowRegionTest {
    private static final int CX=-2,CZ=3;
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,128);
    private static final ChunkSectionNbt.Registry BIOMES=VanillaWorldRegistries.v26_4_1().biomes();
    private static final int AIR=FeatureRegion.AIR,VOID=FeatureRegion.VOID;
    private static final String BIOME="minecraft:forest";
    private record Assets(Path root,FeatureFacts facts,SurfaceAssets surface,CarverAssets carver){}
    private record Scene(FeatureRegion world,List<FeatureRegion.Chunk> bodies){}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static int state(String name){return SurfaceAssets.state("minecraft:"+name);}
    private static String hex(byte[] bytes){return HexFormat.of().formatHex(bytes);}
    private static byte[] sha(byte[] bytes)throws Exception{return MessageDigest.getInstance("SHA-256").digest(bytes);}
    private static void word(MessageDigest d,int value){d.update((byte)value);d.update((byte)(value>>>8));d.update((byte)(value>>>16));d.update((byte)(value>>>24));}
    private static Assets assets(Path root)throws IOException{return new Assets(root,FeatureFacts.open(root.resolve("features.gz")),SurfaceAssets.open(root.resolve("surface.json.gz")),CarverAssets.open(root.resolve("carvers.json.gz")));}
    private static List<NoiseTerrain.Chunk> controlled(int stone,int cave,int high,int water){
        var out=new ArrayList<NoiseTerrain.Chunk>();
        for(int ci=0;ci<9;ci++){
            int[] states=new int[LEVEL.height()*256],floor=new int[256],surface=new int[256];
            int height=ci>=3?(ci==7?128:16):0;
            Arrays.fill(states,0,height*256,stone);Arrays.fill(floor,-64+height);Arrays.fill(surface,-64+height);
            if(ci==1)states[2*4096+1]=cave;
            if(ci==2)states[5*4096+5]=VOID;
            if(ci==4)states[4*4096+7]=cave;
            if(ci==5)states[6*4096+8]=high;
            if(ci==6)states[4*4096+6]=water;
            if(ci==8)Arrays.fill(states,7*4096,8*4096,cave);
            out.add(new NoiseTerrain.Chunk(LEVEL,states,floor,surface,Collections.nCopies(8,List.<Integer>of())));
        }
        return List.copyOf(out);
    }
    private static Scene controlledScene(Assets a,List<NoiseTerrain.Chunk> base,boolean narrow){
        var bodies=new ArrayList<FeatureRegion.Chunk>();
        for(var terrain:base)bodies.add(narrow?FeatureRegion.Chunk.freshStock(terrain):new FeatureRegion.Chunk(terrain));
        var region=FeatureRegion.withRetainedBiomes(CX,CZ,a.facts,bodies,42,(x,y,z)->BIOME,a.surface,0,128);
        return new Scene(region,bodies);
    }
    private static String[] cut(Scene scene)throws Exception{
        var counts=MessageDigest.getInstance("SHA-256");var raw=MessageDigest.getInstance("SHA-256");var normal=MessageDigest.getInstance("SHA-256");
        var heights=MessageDigest.getInstance("SHA-256");var marks=MessageDigest.getInstance("SHA-256");var lengths=new ArrayList<String>();
        for(var body:scene.bodies){
            lengths.add(Integer.toString(body.logicalEntries()));
            for(int count:body.nonAir)word(counts,count);
            for(int i=0;i<32768;i++){
                word(raw,body.rawBlock(i));word(normal,body.state(new Pos(i&15,(i>>>8)-64,(i>>>4)&15)));
            }
            for(var row:body.post){word(marks,row.size());for(int mark:row)word(marks,mark);}
            for(var queue:List.of(body.blocksScheduled,body.fluidsScheduled)){
                word(marks,queue.size());for(var t:queue.values()){word(marks,t.kind());word(marks,t.pos().x());word(marks,t.pos().y());word(marks,t.pos().z());word(marks,t.priority());}
            }
        }
        for(int ci=0;ci<scene.bodies.size();ci++){
            int ox=(-3+ci%3)*16,oz=(2+ci/3)*16;
            for(var kind:WorldChunk.Heightmap.values())for(int z=0;z<16;z++)for(int x=0;x<16;x++)word(heights,scene.world.height(kind,ox+x,oz+z));
        }
        return new String[]{String.join(",",lengths),hex(counts.digest()),hex(raw.digest()),hex(normal.digest()),hex(heights.digest()),hex(marks.digest())};
    }
    private static void apply(Scene scene,String[] f){
        int mode=Integer.parseInt(f[1]),x=Integer.parseInt(f[2]),y=Integer.parseInt(f[3]),z=Integer.parseInt(f[4]),state=Integer.parseInt(f[5]),flags=Integer.parseInt(f[6]);
        var p=new Pos(x,y,z);var w=scene.world;
        switch(mode){
            case 0 -> check(w.set(p,state,flags),"ordinary stock region write refused");
            case 1 -> w.direct(p,state);
            case 2 -> w.mark(p);
            case 3 -> w.schedule(false,state,p,flags);
            case 4 -> w.schedule(true,state,p,0);
            default -> throw new AssertionError("unknown region operation");
        }
    }
    private static Map<ChunkPos,List<RuntimePalette>> uniformQuarts(ChunkPos center,int sections){
        var p=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,BIOMES.size(),BIOMES.decode(new StringTag(BIOME)));
        var out=new HashMap<ChunkPos,List<RuntimePalette>>();var rows=Collections.nCopies(sections,p);
        for(var n:FeatureDependencyPlan.window(center,1))out.put(n,rows);
        return out;
    }
    private static byte[] nativeRaw(Path folder,String body)throws IOException{
        if(folder!=null)return Files.readAllBytes(folder.resolve(body).resolve("raw.nbt"));
        try(var in=new GZIPInputStream(Objects.requireNonNull(StockNarrowRegionTest.class.getResourceAsStream("/calcite/world/stock-narrow-region-"+body+".nbt.gz")))){return in.readAllBytes();}
    }
    private static void physical(Scene compact,Scene scalar,Path folder,String[] f)throws Exception{
        int ci=Integer.parseInt(f[1]);var at=new ChunkPos(Integer.parseInt(f[2]),Integer.parseInt(f[3]));
        byte[] raw=nativeRaw(folder,f[1]);check(raw.length==Integer.parseInt(f[4])&&hex(sha(raw)).equals(f[5]),"native physical narrow receipt identity");
        if(folder!=null)try(var disk=AnvilRegionFile.openReadOnly(folder.resolve(f[1]).resolve("region"),at.regionX(),at.regionZ())){
            check(Arrays.equals(raw,disk.read(at).orElseThrow()),"native narrow storage cold "+ci);
        }
        var a=FeatureRegion.handoffPrepared(at,compact.bodies.get(ci),42,uniformQuarts(at,8));
        var b=FeatureRegion.handoffPrepared(at,scalar.bodies.get(ci),42,uniformQuarts(at,8));
        var compactDoc=FreshStockLighting.parkOrdinaryInitializeLight(new FreshStockDecoration.Column(a.terrain(),a.ticks()),0);
        var denseDoc=FreshStockLighting.parkOrdinaryInitializeLight(new FreshStockDecoration.Column(b.terrain(),b.ticks()),0);
        byte[] data=compactDoc.bytes();check(Arrays.equals(data,denseDoc.bytes()),"dense/compact actual save bytes "+ci);
        check(Arrays.equals(data,raw),"native actual parked raw bytes "+ci);
        var nd=ChunkNbtDocument.read(raw);var jd=ChunkNbtDocument.read(data);
        check(nd.status().orElseThrow().equals("minecraft:initialize_light")&&nd.status().equals(jd.status()),"native actual parked status");
        check(Arrays.equals(SavedTerrainColumns.blocks(nd,LEVEL),SavedTerrainColumns.blocks(jd,LEVEL)),"native actual save blocks "+ci);
        for(int y=-4;y<4;y++){
            var n=nd.section(y).orElseThrow().palette(RuntimePalette.Kind.BIOMES,BIOMES).orElseThrow();
            var j=jd.section(y).orElseThrow().palette(RuntimePalette.Kind.BIOMES,BIOMES).orElseThrow();
            for(int i=0;i<4096;i++)check(n.get(i)==j.get(i),"native actual save biomes "+ci+"/"+y+"/"+i);
        }
        for(String field:List.of("Heightmaps","PostProcessing","block_ticks","fluid_ticks","structures","block_entities","DataVersion","LastUpdate","InhabitedTime"))
            check(Objects.equals(nd.tag().children().get(field),jd.tag().children().get(field)),"native narrow field "+ci+"/"+field);
        Path root=Files.createTempDirectory("stock-narrow-region-");
        try{
            try(var disk=AnvilRegionFile.open(root,at.regionX(),at.regionZ(),true)){compactDoc.writeTo(disk,AnvilCompression.DEFLATE,1);}
            try(var disk=AnvilRegionFile.openReadOnly(root,at.regionX(),at.regionZ())){check(Arrays.equals(data,disk.read(at).orElseThrow()),"Java cold narrow data "+ci);}
            if(folder!=null)Files.write(folder.resolve(f[1]).resolve("java.nbt"),data);
            System.out.printf("native physical controlled center %d: 32768 block/biome IDs each, exact fields & cold; native %d / Java %d bytes, raw exact %s%n",ci,raw.length,data.length,Arrays.equals(raw,data));
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static byte[] fixture(Path folder)throws IOException{
        if(folder!=null)return Files.readAllBytes(folder.resolveSibling("native.log"));
        try(var in=new GZIPInputStream(Objects.requireNonNull(StockNarrowRegionTest.class.getResourceAsStream("/calcite/world/stock-narrow-region-native.tsv.gz")))){return in.readAllBytes();}
    }
    private static void verify(Assets assets,Path folder)throws Exception{
        Scene compact=null,scalar=null;int cuts=0,ops=0,physical=0;
        byte[] witness=fixture(folder);
        check(witness.length==10910&&hex(sha(witness)).equals("9c137cd88876a043d25e8935c01e82444d80ca358916c1a82e5644b5a7534301"),"exact native narrow region transcript");
        for(String line:new String(witness,StandardCharsets.UTF_8).split("\n")){
            if(line.isBlank())continue;String[] f=line.split("\\|",-1);
            switch(f[0]){
                case "states" -> {
                    int stone=state("stone"),cave=state("cave_air"),high=state("pale_moss_block"),water=state("water");
                    int[] ids={AIR,stone,cave,VOID,high,state("soul_sand"),state("red_mushroom"),water,BIOMES.decode(new StringTag(BIOME))};
                    for(int i=0;i<ids.length;i++)check(ids[i]==Integer.parseInt(f[i+1]),"actual native stock state ID "+i);
                    check(high>32767,"must exercise unsigned ID");
                    var base=controlled(stone,cave,high,water);compact=controlledScene(assets,base,true);scalar=controlledScene(assets,base,false);
                    check(compact.bodies.stream().allMatch(FeatureRegion.Chunk::narrowOwner)&&scalar.bodies.stream().noneMatch(FeatureRegion.Chunk::narrowOwner),"independent stock and explicit scalar owners");
                    var original=base.get(4);int[] floor=new int[256],surface=new int[256];original.copyGenerationHeights(floor,surface);
                    var stock=ChunkProperties.vanilla26_4_1();var foreign=stock.withBiomeRegistry(stock.biomeCount()+1,stock.plainsBiome());
                    var wide=new NoiseTerrain.Chunk(LEVEL,original.copyBlocks(),floor,surface,Collections.nCopies(8,List.<Integer>of()),stock,true);
                    var rebound=new NoiseTerrain.Chunk(LEVEL,original.copyBlocks(),floor,surface,Collections.nCopies(8,List.<Integer>of()),foreign,false);
                    check(!FeatureRegion.Chunk.freshStock(wide).narrowOwner()&&!FeatureRegion.Chunk.freshStock(rebound).narrowOwner(),"wide/rebound source must remain dense");
                }
                case "op" -> {apply(Objects.requireNonNull(compact),f);apply(Objects.requireNonNull(scalar),f);ops++;}
                case "cut" -> {
                    var actual=cut(Objects.requireNonNull(compact));var original=cut(Objects.requireNonNull(scalar));
                    check(Arrays.equals(actual,Arrays.copyOfRange(f,2,f.length)),"native narrow turn "+f[1]+" actual="+Arrays.toString(actual)+" expected="+Arrays.toString(Arrays.copyOfRange(f,2,f.length)));
                    check(Arrays.equals(Arrays.copyOfRange(actual,1,actual.length),Arrays.copyOfRange(original,1,original.length)),"dense/narrow turn "+f[1]);cuts++;
                }
                case "parked" -> {physical(Objects.requireNonNull(compact),Objects.requireNonNull(scalar),folder,f);physical++;}
                default -> throw new AssertionError("unexpected fixture row "+line);
            }
        }
        check(cuts==26&&ops==25&&physical==4,"incomplete native narrow fixture");
        System.out.printf("native %d region cuts, %d setter/queue operations, %d raw and normal cells each; %d exact parked physical columns%n",cuts,ops,cuts*9*32768,physical);
    }
    private record BenchCut(Assets assets,NoiseTerrain.Level level,ChunkPos center,StockDecorator owner,
                            List<NoiseTerrain.Chunk> terrain,List<List<RuntimePalette>> quart,Map<ChunkPos,List<RuntimePalette>> around,int sea,int genDepth,boolean legacy,boolean sky){}
    private static List<BenchCut> benchCuts(Assets a)throws Exception{
        var result=new ArrayList<BenchCut>();var jar=a.root.resolve("server-26.4.1.jar");var templates=StockStructureTemplates.open(jar);
        for(String dimension:List.of("overworld","nether","end")){
            var pos=switch(dimension){case "overworld" -> new ChunkPos(-46,28);case "nether" -> new ChunkPos(0,0);default -> new ChunkPos(70,17);};
            String setting="minecraft:"+dimension;var source=ClimateBiomeSource.read(dimension.equals("end")?Map.of("type","minecraft:the_end"):Map.of("type","minecraft:multi_noise","preset",setting));
            var level=dimension.equals("overworld")?new NoiseTerrain.Level(-64,384):new NoiseTerrain.Level(0,256);
            var shape=a.surface.readSettings(setting);var terrain=new CarverTerrain(a.surface,a.carver,setting,42,source,null,null);
            var owner=new StockDecorator(a.facts,source,new ClimateRouter(setting,42),new CarverProviders.Bounds(shape.minY(),shape.height(),shape.sea()),templates);
            var resolver=source.resolver(new ClimateRouter(setting,42));var around=new HashMap<ChunkPos,List<RuntimePalette>>();
            for(var near:FeatureDependencyPlan.window(pos,2))around.put(near,resolver.quartPalettes(near,level.minY(),level.height()));
            var bodies=new ArrayList<NoiseTerrain.Chunk>();var quarts=new ArrayList<List<RuntimePalette>>();
            for(var near:FeatureDependencyPlan.window(pos,1)){bodies.add(terrain.chunk(near.x(),near.z(),level));quarts.add(around.get(near));}
            result.add(new BenchCut(a,level,pos,owner,List.copyOf(bodies),List.copyOf(quarts),Map.copyOf(around),shape.sea(),shape.height(),shape.legacy(),!dimension.equals("nether")&&!dimension.equals("end")));
        }
        return result;
    }
    private static String biomeAt(BenchCut c,int x,int y,int z){
        var column=c.around.get(new ChunkPos(x>>2,z>>2));int qy=Math.clamp(y,c.level.minY()>>2,(c.level.topExclusive()>>2)-1);
        return ((StringTag)BIOMES.encode(column.get((qy-(c.level.minY()>>2))>>2).get(x&3,qy&3,z&3))).value();
    }
    /** The original classloader uses only the dense constructor and field;
     * no candidate-only method executes on its original compiled classes. */
    public static final class PairSession {
        private final boolean candidate;private final List<BenchCut> cuts;
        public PairSession(boolean candidate)throws Exception{this.candidate=candidate;cuts=benchCuts(assets(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")))));}
        public long[] sample()throws Exception{
            var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();long wall=0,cpu=0,allocation=0,hash=0,before=0,after=0;
            for(var cut:cuts){
                long a=bean.getCurrentThreadAllocatedBytes(),c=bean.getCurrentThreadCpuTime(),t=System.nanoTime();
                var bodies=new ArrayList<FeatureRegion.Chunk>();
                for(var base:cut.terrain)bodies.add(candidate?FeatureRegion.Chunk.freshStock(base):new FeatureRegion.Chunk(base));
                for(var body:bodies)before+=candidate?body.retainedBlockBytes():(long)body.blocks.length*4;
                var pos=cut.center;
                var region=FeatureRegion.withRetainedBiomes(pos.x(),pos.z(),cut.assets.facts,bodies,42,(x,y,z)->biomeAt(cut,x,y,z),cut.assets.surface,cut.sea,cut.genDepth,cut.legacy).withSkyLight(cut.sky);
                cut.owner.decorateFresh(region,pos.x(),pos.z(),42,cut.quart,ignored->{});
                var localQuarts=new HashMap<ChunkPos,List<RuntimePalette>>();
                for(var near:FeatureDependencyPlan.window(pos,1))localQuarts.put(near,cut.around.get(near));
                var out=FeatureRegion.handoffPrepared(pos,bodies.get(4),42,localQuarts);
                wall+=System.nanoTime()-t;cpu+=bean.getCurrentThreadCpuTime()-c;allocation+=bean.getCurrentThreadAllocatedBytes()-a;
                for(var body:bodies){
                    after+=candidate?body.retainedBlockBytes():(long)body.blocks.length*4;
                    hash=hash*31+Arrays.hashCode(candidate?body.denseCopy():body.blocks);
                    hash=hash*31+Arrays.hashCode(body.nonAir);hash=hash*31+Arrays.deepHashCode(body.finalHeights);
                    hash=hash*31+body.post.hashCode();hash=hash*31+body.blocksScheduled.values().hashCode();hash=hash*31+body.fluidsScheduled.values().hashCode();
                }
                for(int sy=cut.level.minY()>>4;sy<cut.level.topExclusive()>>4;sy++)hash=hash*31+out.terrain().storageSection(sy,GeneratedBlockRegistry.stock(),true).tag().hashCode();
            }
            return new long[]{wall,cpu,allocation,hash,before,after};
        }
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){StandaloneSkip.missing("pinned stock play assets");return;}
        verify(assets(Path.of(path)),args.length==0?null:Path.of(args[0]));
    }
}
