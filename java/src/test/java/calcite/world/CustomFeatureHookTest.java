package calcite.world;

import calcite.data.JsonReader;
import calcite.pack.ServerDataPacks;
import calcite.pack.ServerWorldgenBindings;
import java.nio.file.Files;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** CAL-2676 detached placement loan, native pure Site semantics; no guest ABI capabilities. */
public final class CustomFeatureHookTest {
    private static final String KIND="calcite:fixture_feature";
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-32,32);
    private static final FeatureRegion.Pos AT=new FeatureRegion.Pos(0,-12,0);
    private static final int STONE=SurfaceAssets.state("minecraft:stone"),DIRT=SurfaceAssets.state("minecraft:dirt"),AIR=SurfaceAssets.state("minecraft:air");
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static byte[] rows(int... numbers){var bytes=ByteBuffer.allocate(numbers.length*4).order(ByteOrder.LITTLE_ENDIAN);for(int n:numbers)bytes.putInt(n);return bytes.array();}
    private static int[] numbers(byte[] bytes){var in=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);var r=new int[bytes.length/4];for(int i=0;i<r.length;i++)r[i]=in.getInt();return r;}
    private static void throwsArg(Runnable run,String why){try{run.run();throw new AssertionError(why);}catch(IllegalArgumentException expected){}}
    private static void expired(Runnable run){try{run.run();throw new AssertionError("loan escaped callback/thread");}catch(IllegalStateException expected){}}

    private static FeatureRegion region(FeatureFacts facts,SurfaceAssets surfaces,boolean imposter){
        var bodies=new ArrayList<FeatureRegion.Chunk>();
        for(int i=0;i<9;i++){
            int[] states=new int[LEVEL.height()*256],floor=new int[256],surface=new int[256];
            Arrays.fill(floor,LEVEL.minY());Arrays.fill(surface,LEVEL.minY());
            var c=new FeatureRegion.Chunk(new NoiseTerrain.Chunk(LEVEL,states,floor,surface,List.of(List.of(),List.of())));
            if(imposter&&i==4)c.imposter=true;
            bodies.add(c);
        }
        return FeatureRegion.withRetainedBiomes(0,0,facts,bodies,42L,(x,y,z)->"minecraft:plains",surfaces,63,384);
    }

    public static void main(String[] args)throws Exception{
        String feature=System.getenv("CALCITE_TEST_FEATURE_FACTS"),surface=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if(feature==null||surface==null){System.out.println("missing optional verified feature/surface assets");System.exit(77);}
        var facts=FeatureFacts.open(Path.of(feature));var surfaces=SurfaceAssets.open(Path.of(surface));
        var region=region(facts,surfaces,false);
        var saved=new AtomicReference<CustomFeatureHook.Site>();var calls=new AtomicBoolean();
        var rng=WorldgenRandom.xoroshiro(42);var expected=WorldgenRandom.xoroshiro(42);
        var config=(Map<?,?>)JsonReader.parseComponent("{\"type\":\"calcite:fixture_feature\",\"float\":1e+3,\"text\":\"ação\\t\\n\\\"\",\"arr\":[null,true,-0.0]}");
        var valid=new CustomFeatureHook(Map.of(KIND,(input,site)->{
            check(!calls.getAndSet(true),"callback called once");saved.set(site);
            var in=ByteBuffer.wrap(input).order(ByteOrder.LITTLE_ENDIAN);
            check(in.getInt()==0&&in.getInt()==0&&in.getInt()==-12&&in.getInt()==0&&in.getInt()==-32&&in.getInt()==32,"native place header");
            byte[] tail=new byte[in.remaining()];in.get(tail);
            check(new String(tail,StandardCharsets.UTF_8).equals("{\"type\":\"calcite:fixture_feature\",\"float\":1e+3,\"text\":\"ação\\u0009\\n\\\"\",\"arr\":[null,true,-0.0]}"),"native compact JSON bytes");
            for(int bits:new int[]{1,7,12,31,32})check(site.next(bits)==expected.nextBits(bits),"RNG bits "+bits);
            throwsArg(()->site.next(0),"invalid width accepted");throwsArg(()->site.next(33),"invalid width accepted");
            int stoneBlock=FeatureFacts.blockId(STONE);
            check(site.inTag(stoneBlock,"minecraft:base_stone_overworld").orElseThrow(),"stone tag");
            check(!site.inTag(stoneBlock,"minecraft:this_tag_does_not_exist").orElseThrow()&&site.inTag(-1,"minecraft:base_stone_overworld").isEmpty(),"tag invalid/absent");
            check(site.height(WorldChunk.Heightmap.WORLD_SURFACE.ordinal(),0,0).orElseThrow()==-32,"initial height");
            check(site.height(6,0,0).isEmpty()&&site.height(1,32,0).isEmpty(),"height bounds");
            check(site.states(0,0,0,33,0,0).isEmpty()&&site.states(1,0,0,0,0,0).isEmpty(),"box bounds");
            check(site.put(rows(0,-12,0,STONE,0,-11,0,-1))==1&&region.section(AT)==AIR,"bad state atomic");
            check(site.put(rows(0,-12,0,STONE,32,-12,0,DIRT))==2&&region.section(AT)==AIR,"out of region atomic");
            check(site.put(rows(0,-12,0,STONE,0,0,0,DIRT))==2&&region.section(AT)==AIR,"out of height atomic");
            check(site.put(new byte[15])==1&&region.section(AT)==AIR,"bad row atomic");
            check(site.put(rows(-1,-12,0,STONE,0,-12,0,DIRT,-1,-11,0,DIRT,0,-11,0,STONE,0,-12,0,STONE))==0,"ordered bulk rows");
            check(Arrays.equals(numbers(site.states(-1,-12,0,0,-11,0).orElseThrow()),new int[]{STONE,STONE,DIRT,STONE}),"YZX box order");
            check(Arrays.equals(numbers(site.states(31,-12,0,32,-12,0).orElseThrow()),new int[]{AIR,-1}),"outside sentinel");
            check(site.height(WorldChunk.Heightmap.WORLD_SURFACE.ordinal(),0,0).orElseThrow()==-32,"bulk write must not update primed height");
            var error=new AtomicReference<Throwable>();
            var other=new Thread(()->{try{expired(()->site.next(1));}catch(Throwable failure){error.set(failure);}});
            other.start();try{other.join();}catch(InterruptedException bad){throw new RuntimeException(bad);}
            if(error.get()!=null)throw new AssertionError("foreign thread loan",error.get());
            return true;
        }));
        var raw=Map.of("feature",config,"placement",List.of());
        var bounds=new CarverProviders.Bounds(-32,32,63);
        throwsArg(()->new PlacedBlockFeature(raw,facts,bounds),"unclaimed feature accepted");
        throwsArg(()->new CustomFeatureHook(Map.of("minecraft:ore",(a,b)->true)),"vanilla override accepted");
        throwsArg(()->new CustomFeatureHook(Map.of("minecraft:blue_ice",(a,b)->true)),"unimplemented vanilla override accepted");
        throwsArg(()->new CustomFeatureHook(Map.of("*",(a,b)->true)),"wildcard accepted");
        var placed=PlacedBlockFeature.withCustomFeatureHook(raw,facts,bounds,()->null,valid);
        check(placed.place(region,rng,AT)&&calls.get(),"explicit placed feature not dispatched");
        check(rng.nextInt()==expected.nextInt(),"invalid RNG width did not preserve stream");
        expired(()->saved.get().next(1));expired(()->saved.get().put(rows(0,-12,0,DIRT)));
        check(region.section(AT)==STONE,"expired site changed block");
        check(!placed.place(region(facts,surfaces,true),rng,AT),"imposter site exposed");

        // Native callback fault/false stops the remaining feature work, but admitted ordinary
        // writes and random draws already taken are not rolled back.
        var failed=new CustomFeatureHook(Map.of(KIND,(input,site)->{
            check(site.put(rows(0,-12,0,DIRT))==0,"write before callback fault");
            site.next(8);throw new IllegalStateException("fixture failure");
        }));
        var failedPlaced=PlacedBlockFeature.withCustomFeatureHook(raw,facts,bounds,()->null,failed);
        expected.nextBits(8);
        check(!failedPlaced.place(region,rng,AT)&&region.section(AT)==DIRT,"fault lost already committed write");
        check(rng.nextInt()==expected.nextInt(),"fault rolled back RNG");
        nativeFixture(facts,surfaces);
        selectedPack(facts,surfaces);
        System.out.println("CAL-2676 detached custom feature: compact native input, actual placement hook, RNG 1/7/12/31/32, tags/heights, YZX borders, transactional bulk rejection, ordered writes, no height update, fault retains writes/RNG, expired and foreign-thread loans, stock claim and imposter refused");
    }

    // Same literal native tests in src/test/custom_features.calx: seed 77, each
    // of the nine 0..64 columns holds one stone at local (4,10,4).
    private static void nativeFixture(FeatureFacts facts,SurfaceAssets surfaces){
        var level=new NoiseTerrain.Level(0,64);var bodies=new ArrayList<FeatureRegion.Chunk>();
        for(int j=0;j<9;j++){
            int[] blocks=new int[64*256];blocks[(10<<8)|(4<<4)|4]=STONE;
            bodies.add(new FeatureRegion.Chunk(new NoiseTerrain.Chunk(level,blocks,new int[256],new int[256],
                    List.of(List.of(),List.of(),List.of(),List.of()))));
        }
        var world=FeatureRegion.withRetainedBiomes(0,0,facts,bodies,1L,(x,y,z)->"minecraft:plains",surfaces,63,64);
        var pos=new FeatureRegion.Pos(4,11,4);var legacy=WorldgenRandom.legacy(77);var modern=WorldgenRandom.xoroshiro(77);
        var legacyTwin=WorldgenRandom.legacy(77);var modernTwin=WorldgenRandom.xoroshiro(77);
        var hook=new CustomFeatureHook(Map.of(
                "probe:legacy",(input,site)->{for(int bits:new int[]{1,5,24,31,32})check(site.next(bits)==legacyTwin.nextBits(bits),"native legacy draws");return false;},
                "probe:worldgen",(input,site)->{for(int bits:new int[]{1,5,24,31,32})check(site.next(bits)==modernTwin.nextBits(bits),"native worldgen draws");return false;},
                "probe:pillar",(input,site)->{
                    var in=ByteBuffer.wrap(input).order(ByteOrder.LITTLE_ENDIAN);
                    check(Arrays.equals(new int[]{in.getInt(),in.getInt(),in.getInt(),in.getInt(),in.getInt(),in.getInt()},new int[]{0,4,11,4,0,64}),"native probe header");
                    byte[] tail=new byte[in.remaining()];in.get(tail);check(new String(tail,StandardCharsets.UTF_8).equals("{\"type\":\"probe:pillar\",\"height\":3}"),"native pillar JSON");
                    check(site.height(1,4,4).orElseThrow()==11&&site.height(3,5,4).orElseThrow()==0&&site.height(3,-12,20).orElseThrow()==11&&site.height(3,64,4).isEmpty()&&site.height(6,4,4).isEmpty(),"native height assertions");
                    int[] box=numbers(site.states(3,9,4,5,10,4).orElseThrow());check(box.length==6,"native box size");for(int i=0;i<6;i++)check((box[i]==STONE)==(i==4),"native box order");
                    check(numbers(site.states(4,-1,4,4,-1,4).orElseThrow())[0]==-1&&numbers(site.states(40,5,4,40,5,4).orElseThrow())[0]==-1,"native sentinel");
                    check(site.states(5,5,5,4,5,5).isEmpty()&&site.states(0,0,0,33,0,0).isEmpty()&&site.states(0,0,0,32,0,0).isPresent(),"native box limits");
                    check(site.put(rows(4,11,4,STONE,40,11,4,STONE))==2&&site.put(rows(4,11,4,STONE,4,64,4,STONE))==2,"native outside row");
                    check(site.put(rows(4,11,4,STONE,4,12,4,VanillaWorldRegistries.v26_4_1().blockStates().size()))==1&&site.put(new byte[]{1,2,3})==1,"native invalid row");
                    check(numbers(site.states(4,11,4,4,11,4).orElseThrow())[0]!=STONE&&site.put(new byte[0])==0,"native atomic empty rows");
                    check(site.put(rows(4,11,4,STONE,-16,0,31,STONE))==0&&numbers(site.states(-16,0,31,-16,0,31).orElseThrow())[0]==STONE,"native valid row");
                    return true;
                }));
        check(!hook.prepare("probe:legacy",Map.of("type","probe:legacy")).place(world,legacy,pos)&&legacy.nextInt()==legacyTwin.nextInt(),"native legacy stream exit");
        check(!hook.prepare("probe:worldgen",Map.of("type","probe:worldgen")).place(world,modern,pos)&&modern.nextInt()==modernTwin.nextInt(),"native modern stream exit");
        var configured=(Map<?,?>)JsonReader.parseComponent("{\"type\":\"probe:pillar\",\"height\":3}");
        var untouched=WorldgenRandom.legacy(77);var twin=WorldgenRandom.legacy(77);
        check(hook.prepare("probe:pillar",configured).place(world,untouched,pos)&&world.section(pos)==STONE&&untouched.nextInt()==twin.nextInt(),"native pillar output/unchanged RNG");
        System.out.println("mirrored native test/custom_features fixture: seed77, height64, complete height/box/status/two-row/RNG assertions");
    }

    // Selected ordinary pack and the same count/in_square/heightmap placement chain
    // from native test/plugin_live_features.calx; host is still an explicit Java caller.
    private static void selectedPack(FeatureFacts facts,SurfaceAssets surfaces)throws Exception{
        var root=Files.createTempDirectory("custom-feature-site");
        try {
            var pack=root.resolve("datapacks/probe");
            var data=pack.resolve("data/probe/worldgen");
            Files.createDirectories(data.resolve("feature"));Files.createDirectories(data.resolve("placed_feature"));
            Files.writeString(pack.resolve("pack.mcmeta"),"{\"pack\":{\"description\":\"custom feature fixture\",\"min_format\":121,\"max_format\":121}}");
            String config="{\"type\":\"probe:pillar\",\"height\":3,\"extra\":1e+2}";
            Files.writeString(data.resolve("feature/quiet.json"),config);
            Files.writeString(data.resolve("feature/stock.json"),"{\"type\":\"minecraft:no_op\"}");
            Files.writeString(data.resolve("placed_feature/quiet.json"),
                    "{\"feature\":\"probe:quiet\",\"placement\":[{\"type\":\"minecraft:count\",\"count\":4},{\"type\":\"minecraft:in_square\"},{\"type\":\"minecraft:heightmap\",\"heightmap\":\"WORLD_SURFACE_WG\"}]}");
            Files.writeString(data.resolve("placed_feature/invalid.json"),"{\"feature\":\"probe:stock\",\"placement\":[]}");
            var packs=ServerDataPacks.open(root,Optional.of(new LevelData.DataPacks(List.of("vanilla","file/probe"),List.of())),LevelData.VANILLA_FEATURES);
            var bodies=new ArrayList<FeatureRegion.Chunk>();
            for(int i=0;i<9;i++){
                int[] states=new int[LEVEL.height()*256],floor=new int[256],surface=new int[256];
                Arrays.fill(states,12*256,13*256,STONE);Arrays.fill(floor,-19);Arrays.fill(surface,-19);
                bodies.add(new FeatureRegion.Chunk(new NoiseTerrain.Chunk(LEVEL,states,floor,surface,List.of(List.of(),List.of()))));
            }
            var world=FeatureRegion.withRetainedBiomes(0,0,facts,bodies,42L,(x,y,z)->"minecraft:plains",surfaces,63,384);
            var seen=new ArrayList<FeatureRegion.Pos>();
            var rng=WorldgenRandom.legacy(77);var twin=WorldgenRandom.legacy(77);
            var hook=new CustomFeatureHook(Map.of("probe:pillar",(input,site)->{
                var in=ByteBuffer.wrap(input).order(ByteOrder.LITTLE_ENDIAN);
                check(in.getInt()==0,"pack input op");
                var pos=new FeatureRegion.Pos(in.getInt(),in.getInt(),in.getInt());seen.add(pos);
                check(pos.y()==-19&&site.height(1,pos.x(),pos.z()).orElseThrow()==-19,"pack placement height");
                check(in.getInt()==-32&&in.getInt()==32,"pack level bounds");
                byte[] json=new byte[in.remaining()];in.get(json);check(new String(json,StandardCharsets.UTF_8).equals(config),"pack lexemes/key order lost");
                twin.nextInt(16);twin.nextInt(16);
                check(site.next(5)==twin.nextBits(5),"pack shared modifier RNG");
                return site.put(rows(pos.x(),pos.y(),pos.z(),DIRT))==0;
            }),new ServerWorldgenBindings(packs));
            // Predict each ordinary in_square draw before the synchronous callback.
            var expected=new ArrayList<FeatureRegion.Pos>();
            var order=WorldgenRandom.legacy(77);
            for(int i=0;i<4;i++){expected.add(new FeatureRegion.Pos(order.nextInt(16),-19,order.nextInt(16)));order.nextBits(5);}
            var bounds=new CarverProviders.Bounds(-32,32,63);
            var placed=PlacedBlockFeature.withCustomFeatureHook("probe:quiet",facts,bounds,()->null,hook);
            // Fixture callback advances its independent twin before checking the same draw.
            // Use a separate exact order list below; callback itself validates bytes and writes.
            check(placed.place(world,rng,new FeatureRegion.Pos(0,-22,0)),"named pack placement failed");
            check(seen.equals(expected)&&rng.nextInt()==order.nextInt(),"pack placement order/RNG exit");
            for(var pos:seen)check(world.section(pos)==DIRT,"pack bulk write");
            throwsArg(()->PlacedBlockFeature.withCustomFeatureHook("probe:invalid",facts,bounds,()->null,hook),"selected stock override admitted");
            System.out.println("selected ordinary directory pack: 4 exact count/in_square/heightmap placements, input lexemes, RNG exit and section writes");
        }finally{try(var files=Files.walk(root)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);}}
    }

}
