package calcite.world;

import calcite.data.JsonReader;
import calcite.test.StandaloneSkip;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Native features adapter transcripts. Optional raw directory compares every byte. */
public final class StockTreePlacerPlansTest {
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,64);
    private static final String BIOME="minecraft:forest";
    private static final FlatWorldSettings GROUND=new FlatWorldSettings(List.of(
            new FlatWorldSettings.Layer(1,"minecraft:bedrock"),new FlatWorldSettings.Layer(7,"minecraft:dirt"),
            new FlatWorldSettings.Layer(1,"minecraft:grass_block")),BIOME,List.of(),true,false);
    private static byte[] placed(PlacedBlockFeature feature,FeatureFacts facts,SurfaceAssets surface)throws Exception{
        var chunks=new ArrayList<FeatureRegion.Chunk>();
        for(int i=0;i<9;i++)chunks.add(new FeatureRegion.Chunk(GROUND.terrain(LEVEL,true)));
        var region=FeatureRegion.withRetainedBiomes(0,0,facts,chunks,42,(x,y,z)->BIOME,surface,0,64);
        var random=WorldgenRandom.xoroshiro(42);
        var bytes=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(bytes)){
            if(!feature.place(region,random,new FeatureRegion.Pos(8,9,8)))throw new AssertionError("tree refused");
            out.writeLong(random.nextLong());
            for(var chunk:chunks)chunk.emit(out,true);
        }
        return bytes.toByteArray();
    }
    private static void frozen(String name,FeatureFacts facts,SurfaceAssets surface)throws Exception{
        var tree=new HashMap<Object,Object>(SurfaceAssets.map(facts.definition("feature","minecraft:"+name)));
        var tr=new HashMap<Object,Object>(SurfaceAssets.map(tree.get("trunk_placer")));
        var leaf=new HashMap<Object,Object>(SurfaceAssets.map(tree.get("foliage_placer")));
        tree.put("trunk_placer",tr);tree.put("foliage_placer",leaf);
        var entry=Map.of("placement",List.of(),"feature",tree);
        var bounds=new CarverProviders.Bounds(0,64,0);
        var before=new PlacedBlockFeature(entry,facts,bounds);
        var expected=placed(before,facts,surface);
        tr.clear();leaf.clear();
        try{new PlacedBlockFeature(entry,facts,bounds);throw new AssertionError("empty placers accepted");}
        catch(IllegalArgumentException invalid){}
        if(!Arrays.equals(expected,placed(before,facts,surface)))throw new AssertionError("mutable placers leaked into "+name);
    }
    public static void main(String[] args)throws Exception{
        String stock=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(stock==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var dir=Path.of(stock);var facts=FeatureFacts.open(dir.resolve("features.gz"));
        var surface=SurfaceAssets.open(dir.resolve("surface.json.gz"));var carvers=CarverAssets.open(dir.resolve("carvers.json.gz"));
        int n=0,bad=0;long bytes=0;
        try(var in=new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockTreePlacerPlansTest.class
                .getResourceAsStream("/calcite/world/stock-tree-placers-native.jsonl")),StandardCharsets.UTF_8))){
            for(String line;(line=in.readLine())!=null;){
                var record=SurfaceAssets.map(JsonReader.parseFrame(line));String id=(String)record.get("id");
                var result=PlacedFeatureOracle.run(SurfaceAssets.map(record.get("input")),surface,carvers,facts);
                if(!result.output().isEmpty()||result.blobs().size()!=1)throw new AssertionError(id+" "+result.output());
                byte[] body=result.blobs().getFirst();
                var hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
                if(!record.get("sha").equals(hash)||body.length!=SurfaceAssets.i(record.get("size"))
                    ||args.length>0&&!Arrays.equals(body,Files.readAllBytes(Path.of(args[0],id.replace('/','-')+".bin")))){
                    System.err.println(id+" mismatch: "+hash);bad++;
                }
                n++;bytes+=body.length;
            }
        }
        if(n!=38||bad!=0)throw new AssertionError(n+" native frames, "+bad+" mismatches");
        for(String name:List.of("azalea_tree","mangrove","cherry","red_poplar"))frozen(name,facts,surface);
        System.out.printf("%d native feature frames, %,d bytes, all four parameterized trunk owners isolated%n",n,bytes);
    }
}
