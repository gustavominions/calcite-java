package calcite.world;

import calcite.pack.*;
import calcite.wire.NbtCodec.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;

public final class DeclaredFeaturePredicateTest {
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,16);
    private static final String TYPE="probe:feature";
    private static final int STONE=SurfaceAssets.state("minecraft:stone");
    private static final int OAK=SurfaceAssets.state("minecraft:oak_log");
    private static final FeatureRegion.Pos A=new FeatureRegion.Pos(4,2,4);
    private static final FeatureRegion.Pos B=new FeatureRegion.Pos(5,2,4);
    private static final FeatureRegion.Pos C=new FeatureRegion.Pos(6,2,4);
    private static final FeatureRegion.Pos D=new FeatureRegion.Pos(7,2,4);
    private static final FeatureRegion.Pos E=new FeatureRegion.Pos(8,2,4);
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    private static void reject(Runnable run){try{run.run();throw new AssertionError("invalid holder accepted");}catch(IllegalArgumentException expected){}}
    private static CompoundTag tag(Map<String,Tag> fields){return new CompoundTag(fields);}
    private static void file(Path pack,String path,String text)throws Exception{
        var dest=pack.resolve(path);Files.createDirectories(dest.getParent());Files.writeString(dest,text);
    }
    private static void placed(Path pack,String name,String modifiers)throws Exception{
        file(pack,"data/probe/worldgen/placed_feature/"+name+".json",
                "{\"feature\":\"probe:fixture\",\"placement\":["+modifiers+"]}");
    }
    private static String filter(String kind,String key,String holder){
        return "{\"type\":\"minecraft:block_predicate_filter\",\"predicate\":{\"type\":\"minecraft:"+kind+"\",\""+key+"\":"+holder+
                ",\"offset\":[0,-1,0]}}";
    }
    private static FeatureRegion region(FeatureFacts facts,SurfaceAssets surface,GeneratedBlockRegistry registry){
        var base=FlatTerrain.registeredColumn(LEVEL,new int[0],registry.properties());
        var bodies=java.util.stream.IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(base)).toList();
        return FeatureRegion.withRetainedBiomes(0,0,facts,bodies,4L,(x,y,z)->"minecraft:plains",surface,0,16);
    }
    private static void check(PlacedBlockFeature placed,FeatureRegion region,WorldgenRandom rng,FeatureRegion.Pos pos,
            boolean expected,int marker,List<FeatureRegion.Pos> calls){
        int before=calls.size();region.direct(pos,0);
        eq(placed.place(region,rng,pos),expected);
        eq(calls.size(),before+(expected?1:0));
        eq(region.section(pos),expected?marker:0);
        if(expected)eq(calls.getLast(),pos);
    }
    public static void main(String[] args)throws Exception{
        String feature=System.getenv("CALCITE_TEST_FEATURE_FACTS"),surfaces=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if(feature==null||surfaces==null){calcite.test.StandaloneSkip.missing("verified feature/surface facts");return;}
        var facts=FeatureFacts.open(Path.of(feature));var surface=SurfaceAssets.open(Path.of(surfaces));
        var property=tag(Map.of("type",new ListTag(8,List.of(new StringTag("a"),new StringTag("b")))));
        var target=new GeneratedBlockDeclarations.Definition("probe:target",tag(Map.of("template",new StringTag("stone"),"properties",property)));
        var other=new GeneratedBlockDeclarations.Definition("probe:other",tag(Map.of("template",new StringTag("stone"))));
        var bound=GeneratedBlockDeclarations.bind(List.of(target,other));
        var registry=bound.registry();var codec=registry.stateCodec();
        int custom=codec.firstState(codec.blockType("probe:target")),marker=codec.defaultState(codec.blockType("probe:other"));
        var region=region(facts,surface,registry);
        region.direct(A.move(0,-1,0),custom);
        region.direct(B.move(0,-1,0),custom+1);
        region.direct(C.move(0,-1,0),marker); // Same vanilla template, wrong custom block identity.
        region.direct(D.move(0,-1,0),STONE);
        region.direct(E.move(0,-1,0),OAK);
        var root=Files.createTempDirectory("declared-feature-predicates");
        try{
            var pack=root.resolve("datapacks/probe");
            file(pack,"pack.mcmeta","{\"pack\":{\"description\":\"filter fixture\",\"min_format\":121,\"max_format\":121}}");
            file(pack,"data/probe/worldgen/feature/fixture.json","{\"type\":\"probe:feature\"}");
            file(pack,"data/minecraft/tags/block/logs.json","{\"replace\":true,\"values\":[\"probe:target\"]}");
            file(pack,"data/probe/tags/block/targets.json","{\"values\":[\"#minecraft:logs\",{\"id\":\"probe:missing\",\"required\":false}]}");
            placed(pack,"single",filter("matching_blocks","blocks","\"probe:target\""));
            placed(pack,"tag",filter("matching_block_tag","tag","\"probe:targets\""));
            placed(pack,"holder",filter("matching_blocks","blocks","\"#probe:targets\""));
            placed(pack,"list",filter("matching_blocks","blocks","[\"probe:target\",\"minecraft:stone\"]"));
            placed(pack,"missing_tag",filter("matching_block_tag","tag","\"probe:missing\""));
            placed(pack,"missing_holder",filter("matching_blocks","blocks","\"#probe:missing\""));
            placed(pack,"bad_list",filter("matching_blocks","blocks","[\"#probe:targets\"]"));
            placed(pack,"bad_name",filter("matching_blocks","blocks","\"probe:missing\""));
            placed(pack,"wrong_tag_syntax",filter("matching_block_tag","tag","\"#probe:targets\""));
            placed(pack,"wrong_registry","{\"type\":\"minecraft:in_square\"},"+filter("matching_blocks","blocks","\"probe:target\""));
            placed(pack,"scan","{\"type\":\"minecraft:environment_scan\",\"direction_of_search\":\"down\",\"max_steps\":4,"+
                    "\"target_condition\":{\"type\":\"minecraft:matching_blocks\",\"blocks\":\"probe:target\"},"+
                    "\"allowed_search_condition\":{\"type\":\"minecraft:matching_blocks\",\"blocks\":\"minecraft:air\"}}");
            var packs=ServerDataPacks.open(root,Optional.of(new LevelData.DataPacks(List.of("vanilla","file/probe"),List.of())),LevelData.VANILLA_FEATURES);
            var twin=WorldgenRandom.legacy(99);var rng=WorldgenRandom.legacy(99);
            var calls=new ArrayList<FeatureRegion.Pos>();
            var hook=CustomFeatureHook.forDeclaredBlocks(Map.of(TYPE,(input,site)->{
                var in=ByteBuffer.wrap(input).order(ByteOrder.LITTLE_ENDIAN);eq(in.getInt(),0);
                var pos=new FeatureRegion.Pos(in.getInt(),in.getInt(),in.getInt());calls.add(pos);
                eq(site.next(5),twin.nextBits(5));
                return site.put(ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                        .putInt(pos.x()).putInt(pos.y()).putInt(pos.z()).putInt(marker).array())==0;
            }),new ServerWorldgenBindings(packs),bound,facts);
            var bounds=new CarverProviders.Bounds(0,16,0);
            java.util.function.Function<String,PlacedBlockFeature> load=name->PlacedBlockFeature.withCustomFeatureHook(
                    "probe:"+name,facts,bounds,()->null,hook);
            for(String kind:List.of("single","tag","holder")){
                var placed=load.apply(kind);
                check(placed,region,rng,A,true,marker,calls);
                check(placed,region,rng,B,true,marker,calls);
                check(placed,region,rng,C,false,marker,calls);
                check(placed,region,rng,D,false,marker,calls);
                check(placed,region,rng,E,false,marker,calls);
            }
            var list=load.apply("list");
            check(list,region,rng,A,true,marker,calls);
            check(list,region,rng,D,true,marker,calls);
            check(list,region,rng,C,false,marker,calls);
            check(load.apply("missing_tag"),region,rng,A,false,marker,calls);
            for(String bad:List.of("missing_holder","bad_list","bad_name","wrong_tag_syntax"))
                reject(()->load.apply(bad));
            region.direct(A,0);
            var scan=load.apply("scan");
            eq(scan.place(region,rng,A.move(0,2,0)),true);
            eq(calls.getLast(),A.move(0,-1,0));eq(region.section(A.move(0,-1,0)),marker);
            eq(calls.size(),9);eq(rng.nextInt(),twin.nextInt());
            // A different same-sized declaration order is refused before the
            // in_square modifier can consume RNG or compare unrelated block IDs.
            var reordered=GeneratedBlockDeclarations.bind(List.of(other,target));
            var wrong=region(facts,surface,reordered.registry());
            var guardRng=WorldgenRandom.legacy(7);var guardTwin=WorldgenRandom.legacy(7);
            eq(load.apply("wrong_registry").place(wrong,guardRng,A),false);
            eq(guardRng.nextInt(),guardTwin.nextInt());eq(calls.size(),9);
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("declared feature predicates: actual selected matching block/tag/holder/list, two variants, same-template nonmatch, empty tag, invalid holders, environment scan and exact RNG/order");
    }
}
