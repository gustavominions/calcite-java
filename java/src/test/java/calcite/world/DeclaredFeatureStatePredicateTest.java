package calcite.world;

import calcite.pack.*;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Physical detached placement, driven by the native registry/region predicates transcript. */
public final class DeclaredFeatureStatePredicateTest {
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,16);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String TYPE="probe:feature";
    private static final int MARKER=SurfaceAssets.state("minecraft:gold_block");
    private record Row(int id,Tag name,boolean solid,boolean replaceable,int sturdy,int fluid,int amount,boolean source,int matches) {}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void reject(Runnable run){try{run.run();throw new AssertionError("invalid declaration/holder accepted");}catch(IllegalArgumentException expected){}}
    private static Tag tag(String snbt){var parsed=CommandSnbtPrefix.read(snbt,0).orElseThrow();eq(parsed.end(),snbt.length());return parsed.value();}
    private static void file(Path p,String n,String text)throws IOException{var f=p.resolve(n);Files.createDirectories(f.getParent());Files.writeString(f,text);}
    private static void placed(Path pack,String name,String predicate)throws IOException{
        file(pack,"data/probe/worldgen/placed_feature/"+name+".json","{\"feature\":\"probe:fixture\",\"placement\":[{\"type\":\"minecraft:block_predicate_filter\",\"predicate\":"+predicate+"}]}");
    }
    private static FeatureRegion region(FeatureFacts facts,SurfaceAssets surface,GeneratedBlockRegistry registry){
        var base=FlatTerrain.registeredColumn(LEVEL,new int[0],registry.properties());
        var rows=java.util.stream.IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(base)).toList();
        return FeatureRegion.withRetainedBiomes(0,0,facts,rows,4L,(x,y,z)->"minecraft:plains",surface,0,16);
    }
    private static FeatureRegion.Pos pos(int i,int y){return new FeatureRegion.Pos(i&15,y,i>>>4);}
    private static void compare(DeclaredFeatureStateFacts facts,int state,Row row){
        eq(facts.solid(state),row.solid());eq(facts.replaceable(state),row.replaceable());
        for(int d=0;d<6;d++)eq(facts.sturdy(state,d),(row.sturdy()&(1<<d))!=0);
        int p=facts.packedFluid(state);eq((p>>>4)&7,row.fluid());eq(p&15,row.amount());eq((p&128)!=0,row.source());
    }
    public static void main(String[] args)throws Exception{
        String fp=System.getenv("CALCITE_TEST_FEATURE_FACTS"),sp=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if(fp==null||sp==null){calcite.test.StandaloneSkip.missing("verified feature/surface facts");return;}
        var stock=FeatureFacts.open(Path.of(fp));var surface=SurfaceAssets.open(Path.of(sp));
        var definitions=new ArrayList<GeneratedBlockDeclarations.Definition>();var tests=new LinkedHashMap<String,String>();var nativeRows=new ArrayList<Row>();
        try(var in=new BufferedReader(new InputStreamReader(Objects.requireNonNull(DeclaredFeatureStatePredicateTest.class.getResourceAsStream("declared-feature-state-native.tsv")),StandardCharsets.UTF_8))){
            for(String line;(line=in.readLine())!=null;){var fields=line.split("\t",-1);switch(fields[0]){
                case "D"->definitions.add(new GeneratedBlockDeclarations.Definition(fields[1],(CompoundTag)tag(fields[2])));
                case "P"->tests.put(fields[1],fields[2]);
                case "S"->nativeRows.add(new Row(Integer.parseInt(fields[1]),tag(fields[2]),Boolean.parseBoolean(fields[3]),Boolean.parseBoolean(fields[4]),Integer.parseInt(fields[5]),Integer.parseInt(fields[6]),Integer.parseInt(fields[7]),Boolean.parseBoolean(fields[8]),Integer.parseInt(fields[9])));
                case "N"->{eq(Integer.parseInt(fields[1]),90);eq(Integer.parseInt(fields[2]),30);eq(Integer.parseInt(fields[3]),2070);}
                default->throw new AssertionError(line);
            }}
        }
        eq(definitions.size(),7);eq(nativeRows.size(),90);eq(tests.size(),30);
        var bound=GeneratedBlockDeclarations.bind(definitions);var registry=bound.registry();var codec=registry.stateCodec();
        var facts=new DeclaredFeatureStateFacts(bound,stock);
        for(var row:nativeRows){
            eq(codec.decode(row.name()),row.id());eq(codec.encode(row.id()),row.name());compare(facts,row.id(),row);
            eq(registry.properties().fluid(row.id()),row.fluid()!=0);
        }
        // All pinned stock rows still read the original facts, including dry and wet slabs.
        for(int s=0;s<ChunkProperties.vanilla26_4_1().stateCount();s++){
            eq(facts.solid(s),stock.solid(s));eq(facts.replaceable(s),stock.replaceable(s));eq(facts.packedFluid(s),stock.packedFluid(s));
            for(int d=0;d<6;d++)eq(facts.sturdy(s,d),stock.sturdy(s,d));
        }
        for(int bad:new int[]{-1,16,127})reject(()->GeneratedBlockDeclarations.bind(List.of(new GeneratedBlockDeclarations.Definition("probe:bad",(CompoundTag)tag("{fluid:\"water\",fluid_level:"+bad+"}")))));
        var root=Files.createTempDirectory("declared-feature-state-predicate");
        try{
            var pack=root.resolve("datapacks/probe");
            file(pack,"pack.mcmeta","{\"pack\":{\"description\":\"state predicates\",\"min_format\":121,\"max_format\":121}}");
            file(pack,"data/probe/worldgen/feature/fixture.json","{\"type\":\"probe:feature\"}");
            file(pack,"data/minecraft/tags/fluid/water.json","{\"replace\":true,\"values\":[\"minecraft:lava\"]}");
            file(pack,"data/probe/tags/fluid/both.json","{\"values\":[\"minecraft:water\",\"#minecraft:water\",{\"id\":\"#probe:absent\",\"required\":false}]}");
            file(pack,"data/probe/tags/fluid/empty.json","{\"values\":[]}");
            for(var entry:tests.entrySet())placed(pack,entry.getKey(),entry.getValue());
            placed(pack,"bad_tag","{\"type\":\"minecraft:matching_fluids\",\"fluids\":\"#probe:absent\"}");
            placed(pack,"bad_fluid","{\"type\":\"minecraft:matching_fluids\",\"fluids\":\"probe:unbound\"}");
            placed(pack,"bad_holder","{\"type\":\"minecraft:matching_fluids\",\"fluids\":[\"#probe:both\"]}");
            file(pack,"data/probe/worldgen/placed_feature/guard.json","{\"feature\":\"probe:fixture\",\"placement\":[{\"type\":\"minecraft:in_square\"},{\"type\":\"minecraft:block_predicate_filter\",\"predicate\":{\"type\":\"minecraft:solid\"}}]}");
            var packs=ServerDataPacks.open(root,Optional.of(new LevelData.DataPacks(List.of("vanilla","file/probe"),List.of())),LevelData.VANILLA_FEATURES);
            var bindings=new ServerWorldgenBindings(packs);
            var calls=new ArrayList<FeatureRegion.Pos>();var rng=WorldgenRandom.legacy(123);var twin=WorldgenRandom.legacy(123);
            var hook=CustomFeatureHook.forDeclaredBlocks(Map.of(TYPE,(input,site)->{
                var in=ByteBuffer.wrap(input).order(ByteOrder.LITTLE_ENDIAN);eq(in.getInt(),0);
                var at=new FeatureRegion.Pos(in.getInt(),in.getInt(),in.getInt());calls.add(at);
                eq(site.next(9),twin.nextBits(9));
                return site.put(ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(at.x()).putInt(at.y()).putInt(at.z()).putInt(MARKER).array())==0;
            }),bindings,bound,stock);
            var bounds=new CarverProviders.Bounds(0,16,0);
            java.util.function.Function<String,PlacedBlockFeature> load=n->PlacedBlockFeature.withCustomFeatureHook("probe:"+n,stock,bounds,()->null,hook);
            for(String bad:List.of("bad_tag","bad_fluid","bad_holder"))reject(()->load.apply(bad));
            var w=region(stock,surface,registry);
            for(int i=0;i<nativeRows.size();i++)w.direct(pos(i,1),nativeRows.get(i).id());
            int p=0,positive=0;
            for(String name:tests.keySet()){
                var placement=load.apply(name);
                for(int i=0;i<nativeRows.size();i++){
                    var row=nativeRows.get(i);var at=pos(i,2);w.direct(at,0);
                    boolean expected=(row.matches()&(1<<p))!=0;int before=calls.size();
                    boolean actual=placement.place(w,rng,at);
                    if(actual!=expected)throw new AssertionError(name+" state="+row.id()+" actual="+actual+" expected="+expected);
                    eq(calls.size(),before+(expected?1:0));eq(w.section(at),expected?MARKER:0);
                    if(expected){positive++;eq(calls.getLast(),at);}
                    w.direct(at,0);
                }
                p++;
            }
            eq(rng.nextInt(),twin.nextInt());eq(calls.size(),positive);
            // Physical detached generation handoff and durable names, not a newly admitted live world.
            var biomeRows=new HashMap<ChunkPos,List<RuntimePalette>>();
            for(var c:FeatureDependencyPlan.window(CENTER,1))biomeRows.put(c,List.of(new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,
                    registry.properties().biomeCount(),registry.properties().plainsBiome())));
            var terrain=w.handoff(CENTER,biomeRows).terrain();
            var doc=ChunkNbtDocument.createFull(CENTER,0).withSection(terrain.storageSection(0,registry,true));
            var folder=root.resolve("region");
            try(var f=AnvilRegionFile.open(folder,0,0,true)){doc.writeTo(f,AnvilCompression.DEFLATE,17);}
            var rebound=GeneratedBlockDeclarations.bind(definitions.reversed());var coldFacts=new DeclaredFeatureStateFacts(rebound,stock);
            var coldCodec=rebound.registry().stateCodec();
            ChunkNbtDocument disk;
            try(var f=AnvilRegionFile.openReadOnly(folder,0,0)){disk=ChunkNbtDocument.readFrom(f,CENTER).orElseThrow();}
            var palette=disk.section(0).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,coldCodec).orElseThrow();
            for(int i=0;i<nativeRows.size();i++){
                var row=nativeRows.get(i);var at=pos(i,1);int state=palette.get(at.x(),at.y(),at.z());
                eq(coldCodec.encode(state),row.name());compare(coldFacts,state,row);
            }
            // The same-sized reordered registry, saved column, and retrogen are refused before RNG.
            var guard=load.apply("guard");var g=WorldgenRandom.legacy(99);var t=WorldgenRandom.legacy(99);
            eq(guard.place(region(stock,surface,rebound.registry()),g,pos(0,2)),false);
            var saved=region(stock,surface,registry);saved.chunk(0,0).restoreSaved(disk,false);
            eq(guard.place(saved,g,pos(0,2)),false);
            eq(guard.place(region(stock,surface,registry).withBelowZeroWrites(),g,pos(0,2)),false);
            eq(g.nextInt(),t.nextInt());eq(calls.size(),positive);
            System.out.println("native declared state fixtures: "+nativeRows.size()+" states, "+(p*nativeRows.size())+" predicate decisions, "+positive+" actual selected placements, 37840 untouched stock states, 90 cold Anvil rows, 9 scope/malformed refusals");
        }finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
