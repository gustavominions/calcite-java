package calcite.world;

import calcite.pack.*;
import calcite.wire.NbtCodec.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class DeclaredFeatureOwnerTest {
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,16);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final FeatureRegion.Pos AT=new FeatureRegion.Pos(4,5,4);
    private static final int STONE=SurfaceAssets.state("minecraft:stone");
    private static final String TYPE="probe:placed";
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    private static void check(boolean condition,String why){if(!condition)throw new AssertionError(why);}
    private static ListTag words(int n){return new ListTag(8,java.util.stream.IntStream.range(0,n)
            .mapToObj(i->(Tag)new StringTag("v"+i)).toList());}
    private static CompoundTag tag(Map<String,Tag> fields){return new CompoundTag(fields);}
    private static byte[] rows(int... numbers){
        var b=ByteBuffer.allocate(numbers.length*4).order(ByteOrder.LITTLE_ENDIAN);
        for(int n:numbers)b.putInt(n);return b.array();
    }
    private static List<Integer> states(byte[] bytes){
        var in=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        var values=new ArrayList<Integer>();while(in.hasRemaining())values.add(in.getInt());return values;
    }
    private static FeatureRegion region(FeatureFacts facts,SurfaceAssets surface,GeneratedBlockRegistry registry,boolean imposter){
        var base=FlatTerrain.registeredColumn(LEVEL,new int[]{STONE},registry.properties());
        var chunks=java.util.stream.IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(base)).toList();
        if(imposter)chunks.get(4).imposter=true;
        return FeatureRegion.withRetainedBiomes(0,0,facts,chunks,77L,(x,y,z)->"minecraft:plains",surface,0,16);
    }
    private static void file(Path pack,String path,String text)throws Exception{
        var dest=pack.resolve(path);Files.createDirectories(dest.getParent());Files.writeString(dest,text);
    }

    public static void main(String[] args)throws Exception{
        String feature=System.getenv("CALCITE_TEST_FEATURE_FACTS"),surfaces=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if(feature==null||surfaces==null){calcite.test.StandaloneSkip.missing("verified feature/surface facts");return;}
        var facts=FeatureFacts.open(Path.of(feature));var surface=SurfaceAssets.open(Path.of(surfaces));
        // 28,672 mixed-radix states move the lamp above u16 only in the first binding.
        var filler=new GeneratedBlockDeclarations.Definition("probe:filler",tag(Map.of("template",new StringTag("stone"),
                "properties",tag(Map.of("a",words(128),"b",words(224))))));
        var lamp=new GeneratedBlockDeclarations.Definition("probe:lamp",tag(Map.of("template",new StringTag("redstone_lamp"),
                "properties",tag(Map.of("lit",new ListTag(8,List.of(new StringTag("true"),new StringTag("false"))))),
                "default",tag(Map.of("lit",new StringTag("false"))))));
        var declared=GeneratedBlockDeclarations.bind(List.of(filler,lamp));
        var registry=declared.registry();var codec=registry.stateCodec();
        int fillerType=codec.blockType("probe:filler"),lampType=codec.blockType("probe:lamp");
        int low=codec.defaultState(fillerType),high=codec.firstState(lampType),off=codec.defaultState(lampType);
        check(low<65536&&high>65535&&off>high,"test does not span u16 boundary");
        eq(registry.lighting().emission(high),15);eq(registry.lighting().emission(off),0);
        var root=Files.createTempDirectory("declared-feature");
        try{
            var pack=root.resolve("datapacks/probe");
            String meta="{\"pack\":{\"description\":\"declared feature fixture\",\"min_format\":121,\"max_format\":121}}";
            file(pack,"pack.mcmeta",meta);
            String config="{\"type\":\"probe:placed\",\"value\":1e+1}";
            file(pack,"data/probe/worldgen/feature/fixture.json",config);
            file(pack,"data/probe/worldgen/placed_feature/fixture.json",
                    "{\"feature\":\"probe:fixture\",\"placement\":[{\"type\":\"minecraft:heightmap\",\"heightmap\":\"WORLD_SURFACE_WG\"}]}");
            file(pack,"data/minecraft/tags/block/logs.json","{\"replace\":true,\"values\":[\"probe:lamp\"]}");
            file(pack,"data/probe/tags/block/with_filler.json","{\"values\":[\"#minecraft:logs\",\"probe:filler\",{\"id\":\"probe:missing\",\"required\":false}]}");
            file(pack,"data/probe/tags/block/broken.json","{\"values\":[\"probe:missing\",\"probe:lamp\"]}");
            var disabled=root.resolve("datapacks/disabled");
            file(disabled,"pack.mcmeta",meta);
            file(disabled,"data/probe/tags/block/with_filler.json","{\"replace\":true,\"values\":[\"minecraft:stone\"]}");
            var packs=ServerDataPacks.open(root,Optional.of(new LevelData.DataPacks(List.of("vanilla","file/probe"),List.of("file/disabled"))),LevelData.VANILLA_FEATURES);
            var bindings=new ServerWorldgenBindings(packs);
            // Compare every stock tag member against the existing stock facts with
            // the selected packs disabled, not just the handful used by the feature.
            var onlyStock=ServerDataPacks.open(root,Optional.of(new LevelData.DataPacks(
                    List.of("vanilla"),List.of("file/probe","file/disabled"))),LevelData.VANILLA_FEATURES);
            var count=new AtomicInteger();
            var stockProbe=CustomFeatureHook.forDeclaredBlocks(Map.of(TYPE,(input,site)->{
                for(Object name:facts.stockBlockTagDefinitions().keySet()){
                    var members=Set.copyOf(facts.resolve("block","#"+name));
                    for(int block=0;block<codec.blockTypeCount();block++){
                        eq(site.inTag(block,(String)name),Optional.of(members.contains(codec.blockName(block))));
                        count.incrementAndGet();
                    }
                }
                return true;
            }),new ServerWorldgenBindings(onlyStock),declared,facts);
            check(stockProbe.prepare(TYPE,Map.of("type",TYPE)).place(region(facts,surface,registry,false),
                    WorldgenRandom.legacy(3),AT),"stock tag parity probe failed");
            check(count.get()>300000,"incomplete block tag parity probe");
            var region=region(facts,surface,registry,false);
            var rng=WorldgenRandom.legacy(77);var expected=WorldgenRandom.legacy(77);
            var calls=new AtomicInteger();
            var hook=CustomFeatureHook.forDeclaredBlocks(Map.of(TYPE,(input,site)->{
                calls.incrementAndGet();
                var in=ByteBuffer.wrap(input).order(ByteOrder.LITTLE_ENDIAN);
                eq(List.of(in.getInt(),in.getInt(),in.getInt(),in.getInt(),in.getInt(),in.getInt()),List.of(0,4,1,4,0,16));
                byte[] json=new byte[in.remaining()];in.get(json);eq(new String(json,StandardCharsets.UTF_8),config);
                eq(site.next(7),expected.nextBits(7));
                int stoneType=codec.blockType("minecraft:stone"),oakType=codec.blockType("minecraft:oak_log");
                eq(site.inTag(lampType,"minecraft:logs"),Optional.of(true));
                eq(site.inTag(oakType,"minecraft:logs"),Optional.of(false));
                eq(site.inTag(lampType,"probe:with_filler"),Optional.of(true));
                eq(site.inTag(fillerType,"probe:with_filler"),Optional.of(true));
                eq(site.inTag(stoneType,"probe:with_filler"),Optional.of(false));
                eq(site.inTag(lampType,"probe:broken"),Optional.of(false));
                eq(site.inTag(stoneType,"minecraft:base_stone_overworld"),Optional.of(true));
                eq(site.inTag(codec.blockTypeCount(),"probe:with_filler"),Optional.empty());
                eq(site.inTag(high,"probe:with_filler"),Optional.empty()); // states are not block IDs.
                eq(site.height(WorldChunk.Heightmap.WORLD_SURFACE.ordinal(),4,4).orElseThrow(),1);
                eq(site.put(rows(4,1,4,high,5,1,4,codec.size())),1);
                eq(site.put(rows(4,1,4,high,32,1,4,off)),2);
                eq(states(site.states(4,1,4,5,1,4).orElseThrow()),List.of(0,0));
                eq(site.put(rows(4,1,4,low,5,1,4,off,4,1,4,high,4,2,4,low)),0);
                eq(states(site.states(4,1,4,5,2,4).orElseThrow()),List.of(high,off,low,0));
                eq(states(site.states(31,1,4,32,1,4).orElseThrow()),List.of(0,-1));
                eq(site.height(WorldChunk.Heightmap.WORLD_SURFACE.ordinal(),4,4).orElseThrow(),1);
                return true;
            }),bindings,declared,facts);
            var placed=PlacedBlockFeature.withCustomFeatureHook("probe:fixture",facts,new CarverProviders.Bounds(0,16,0),()->null,hook);
            check(placed.place(region,rng,AT),"selected typed placement refused");
            eq(calls.get(),1);eq(rng.nextInt(),expected.nextInt());
            eq(region.section(new FeatureRegion.Pos(4,1,4)),high);
            check(region.chunk(4,4).wide,"wide state did not promote the section owner");
            // Same callback, wrong (stock or reordered) registry facts must never run.
            var rebound=GeneratedBlockDeclarations.bind(List.of(lamp,filler));
            var wrong=region(facts,surface,rebound.registry(),false);
            check(!placed.place(wrong,rng,AT),"different same-sized declaration order admitted");
            check(!placed.place(region(facts,surface,GeneratedBlockRegistry.stock(),false),rng,AT),"stock region admitted");
            check(!placed.place(region(facts,surface,registry,true),rng,AT),"imposter region admitted");
            check(!placed.place(region(facts,surface,registry,false).withBelowZeroWrites(),rng,AT),"retrogen region admitted");
            var legacy=new CustomFeatureHook(Map.of(TYPE,(a,b)->{throw new AssertionError("legacy widened");}),bindings);
            var legacyPlaced=PlacedBlockFeature.withCustomFeatureHook("probe:fixture",facts,new CarverProviders.Bounds(0,16,0),()->null,legacy);
            check(!legacyPlaced.place(region,rng,AT),"legacy stock hook widened");eq(calls.get(),1);

            // Actual detached generation handoff followed by physical Anvil palette save/reopen.
            var neighborhood=new HashMap<ChunkPos,List<RuntimePalette>>();
            for(var p:FeatureDependencyPlan.window(CENTER,1))neighborhood.put(p,List.of(new RuntimePalette(
                    RuntimePalette.Kind.NOISE_BIOMES,registry.properties().biomeCount(),registry.properties().plainsBiome())));
            var terrain=region.handoff(CENTER,neighborhood).terrain();
            var section=terrain.storageSection(0,registry,true);
            var saved=ChunkNbtDocument.createFull(CENTER,0).withSection(section);
            var folder=root.resolve("region");
            try(var f=AnvilRegionFile.open(folder,0,0,true)){saved.writeTo(f,AnvilCompression.DEFLATE,17);}
            ChunkNbtDocument disk;
            try(var f=AnvilRegionFile.openReadOnly(folder,0,0)){disk=ChunkNbtDocument.readFrom(f,CENTER).orElseThrow();}
            var newRegistry=rebound.registry();var newCodec=newRegistry.stateCodec();
            var palette=disk.section(0).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,newCodec).orElseThrow();
            eq(newCodec.encode(palette.get(4,1,4)),codec.encode(high));
            eq(newCodec.encode(palette.get(5,1,4)),codec.encode(off));
            eq(newCodec.encode(palette.get(4,2,4)),codec.encode(low));
            check(palette.get(4,1,4)<65536,"lamp was not rebound into lower state range");
            eq(newRegistry.lighting().emission(palette.get(4,1,4)),15);
            eq(disk.section(0).orElseThrow().palette(RuntimePalette.Kind.NOISE_BIOMES,VanillaWorldRegistries.v26_4_1().biomes())
                    .orElseThrow().get(0,0,0),registry.properties().plainsBiome());
            var savedRegion=region(facts,surface,registry,false);
            savedRegion.chunk(4,4).restoreSaved(disk,false);
            check(!placed.place(savedRegion,rng,AT),"saved proto loan admitted");
            eq(calls.get(),1);
            System.out.println("stock block tag memberships compared: "+count.get());
        }finally{
            try(var files=Files.walk(root)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}
        }
        System.out.println("declared feature owner: 28,674 typed states, selected tags/feature, wide writes, exact registry refusal and real Anvil name rebind");
    }
}
