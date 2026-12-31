package calcite.world;

import calcite.test.StandaloneSkip;
import com.sun.management.ThreadMXBean;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** Run unchanged on either Java implementation. prepare() is outside the placement timer. */
public final class StockTreeDecoratorPlansTest {
    private static final List<String> TREES=List.of("fancy_oak_bees","oak_leaf_litter","jungle_tree","fallen_poplar_tree",
            "mangrove","mega_pine","pale_oak_creaking","red_poplar","fallen_jungle_tree");
    private static final String BIOME="minecraft:forest";
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,64);
    private static final FlatWorldSettings FLOOR=new FlatWorldSettings(List.of(new FlatWorldSettings.Layer(1,"minecraft:bedrock"),
            new FlatWorldSettings.Layer(7,"minecraft:dirt"),new FlatWorldSettings.Layer(1,"minecraft:grass_block")),
            BIOME,List.of(),true,false);
    private record Stock(FeatureFacts facts,SurfaceAssets surface,List<PlacedBlockFeature> trees) {}
    private static Stock prepare()throws Exception {
        String f=System.getenv("CALCITE_TEST_FEATURE_FACTS"),s=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if(f==null||s==null){StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS, CALCITE_TEST_SURFACE_ASSETS");return null;}
        var facts=FeatureFacts.open(Path.of(f));var surface=SurfaceAssets.open(Path.of(s));
        var trees=new ArrayList<PlacedBlockFeature>();
        for(var name:TREES)trees.add(new PlacedBlockFeature(Map.of("feature","minecraft:"+name,"placement",List.of()),
                facts,new CarverProviders.Bounds(0,64,0)));
        return new Stock(facts,surface,trees);
    }
    private static long[] sample(Stock stock,int seedCount,DataOutputStream frames)throws Exception {
        var bean=ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
        long wall=0,cpu=0,allocated=0,checksum=1;
        for(int seed=0;seed<seedCount;seed++)for(int i=0;i<TREES.size();i++){
            long key=42L+seed;var chunks=new ArrayList<FeatureRegion.Chunk>();
            for(int j=0;j<9;j++)chunks.add(new FeatureRegion.Chunk(FLOOR.terrain(LEVEL,true)));
            var region=FeatureRegion.withRetainedBiomes(0,0,stock.facts,chunks,key,(x,y,z)->BIOME,stock.surface,0,64);
            var rng=WorldgenRandom.xoroshiro(key);var origin=new FeatureRegion.Pos(8,9,8);
            long a=bean.getCurrentThreadAllocatedBytes(),c=bean.getCurrentThreadCpuTime(),t=System.nanoTime();
            boolean placed=stock.trees.get(i).place(region,rng,origin);
            wall+=System.nanoTime()-t;cpu+=bean.getCurrentThreadCpuTime()-c;allocated+=bean.getCurrentThreadAllocatedBytes()-a;
            if(!placed)throw new AssertionError("refused "+TREES.get(i)+"/"+key);
            long after=rng.nextLong();checksum=31*checksum+after;
            if(frames!=null){frames.writeUTF(TREES.get(i));frames.writeLong(key);frames.writeLong(after);}
            for(var chunk:chunks){
                checksum=31*checksum+Arrays.hashCode(chunk.blocks);
                if(frames!=null)chunk.emit(frames,true);
            }
        }
        return new long[]{wall,cpu,allocated,checksum};
    }
    private static byte[] capture(Stock stock,PlacedBlockFeature tree)throws Exception {
        var chunks=new ArrayList<FeatureRegion.Chunk>();
        for(int j=0;j<9;j++)chunks.add(new FeatureRegion.Chunk(FLOOR.terrain(LEVEL,true)));
        var region=FeatureRegion.withRetainedBiomes(0,0,stock.facts,chunks,42L,(x,y,z)->BIOME,stock.surface,0,64);
        var rng=WorldgenRandom.xoroshiro(42);var bytes=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(bytes)){
            out.writeBoolean(tree.place(region,rng,new FeatureRegion.Pos(8,9,8)));
            out.writeLong(rng.nextLong());
            for(var chunk:chunks)chunk.emit(out,true);
        }
        return bytes.toByteArray();
    }
    /** A parsed feature owns its decoded plans, not its caller's mutable JSON. */
    private static void isolated(Stock stock)throws Exception {
        var root=new HashMap<Object,Object>(SurfaceAssets.map(stock.facts.definition("feature","minecraft:fallen_poplar_tree")));
        var dirs=new ArrayList<>(List.of("up"));
        var block=new HashMap<String,Object>(Map.of("id","minecraft:red_mushroom"));
        var dec=new HashMap<String,Object>(Map.of("type","minecraft:attached_to_logs","probability",1.0,
                "block_provider",block,"directions",dirs));
        root.put("log_decorators",List.of(dec));
        var entry=Map.of("feature",root,"placement",List.of());
        var bounds=new CarverProviders.Bounds(0,64,0);
        var original=new PlacedBlockFeature(entry,stock.facts,bounds);
        var before=capture(stock,original);
        block.put("id","minecraft:brown_mushroom");dirs.set(0,"west");
        var changed=new PlacedBlockFeature(entry,stock.facts,bounds);
        if(Arrays.equals(before,capture(stock,changed)))throw new AssertionError("changed owner produced same mushrooms");
        dec.put("probability",2.0);dirs.clear();
        try{new PlacedBlockFeature(entry,stock.facts,bounds);throw new AssertionError("invalid plan accepted");}
        catch(IllegalArgumentException expected){ }
        if(!Arrays.equals(before,capture(stock,original)))throw new AssertionError("previous owner reread caller JSON");
    }
    public static void main(String[] args)throws Exception {
        var stock=prepare();if(stock==null)return;
        if(args.length==1&&args[0].equals("bench")){
            for(int i=0;i<3;i++)sample(stock,3,null);
            var result=sample(stock,3,null);
            System.out.printf(Locale.ROOT,"27 placements wall_ms=%.3f cpu_ms=%.3f allocated=%d checksum=%016x%n",
                    result[0]/1e6,result[1]/1e6,result[2],result[3]);return;
        }
        var sha=MessageDigest.getInstance("SHA-256");
        try(var out=new DataOutputStream(new DigestOutputStream(args.length==1?Files.newOutputStream(Path.of(args[0]))
                :OutputStream.nullOutputStream(),sha))){sample(stock,2,out);}
        String hash=HexFormat.of().formatHex(sha.digest());
        if(!hash.equals("2a1f7dcefb24ff7cfab3e51752a771b012aaf4e38754b5c82477c3dc8d9c62db"))
            throw new AssertionError("whole tree frame mismatch: "+hash);
        if(args.length==0)isolated(stock);
        System.out.println("18 authored placements, 2654208 block states, ordered chunks/ticks, RNG: "+hash);
    }
}
