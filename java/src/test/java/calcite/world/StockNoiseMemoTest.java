package calcite.world;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

public final class StockNoiseMemoTest {
    public static void main(String[] args) throws Exception {
        String name="minecraft:overworld";
        long seed=4213L;
        var low=new NoiseTerrain.Level(-64,16);
        var upper=new NoiseTerrain.Level(64,16);
        var source=new NoiseTerrain(name,seed);
        var a=new NoiseTerrain(name,seed);
        var b=new NoiseTerrain(name,seed);
        var memo=new StockNoiseMemo("overworld",seed,64000);
        var first=exact(source.chunk(-5,3,low),memo.chunk(a,-5,3,low,null,null));
        var next=exact(source.chunk(-5,3,upper),memo.chunk(a,-5,3,upper,null,null));

        // A different owner sees the same guarded snapshot, under the same world.
        check(Arrays.equals(first,bytes(memo.chunk(b,-5,3,low,null,null))),"cross-owner result");
        check(Arrays.equals(next,bytes(memo.chunk(b,-5,3,upper,null,null))),"dimension bounds are in the key");
        check(memo.snapshot().hits()==2&&memo.snapshot().misses()==2,"expected two hits");

        NoiseTerrain.DensityAdjustment change=(x,y,z)->-100000f;
        byte[] adjusted=exact(source.chunk(-5,3,low,change),memo.chunk(b,-5,3,low,change,null));
        check(!Arrays.equals(first,adjusted),"adjustment must affect this control chunk");
        var blend=new ClimateRouter.BlendAccess() {
            @Override public float alpha(int x,int z) { return .5f; }
            @Override public float offset(int x,int z) { return .25f; }
            @Override public float density(int x,int y,int z,float value) { return value-1000f; }
        };
        byte[] blended=exact(source.chunk(-5,3,upper,null,blend),memo.chunk(b,-5,3,upper,null,blend));
        check(!Arrays.equals(next,blended),"blend must affect this control chunk");
        check(memo.snapshot().bypassed()==2&&memo.snapshot().entries()==2,"blend/adjustment must neither read nor enter the cache");
        check(Arrays.equals(first,bytes(memo.chunk(b,-5,3,low,null,null))),"bypass must leave the pure entry intact");

        var budget=new StockNoiseMemo(name,seed,13100);
        exact(source.chunk(-5,3,upper),budget.chunk(a,-5,3,upper,null,null));
        exact(source.chunk(-6,3,upper),budget.chunk(a,-6,3,upper,null,null));
        var full=budget.snapshot();
        check(full.entries()==1&&full.bytes()<=full.limit(),"weighted eviction");
        exact(source.chunk(-5,3,upper),budget.chunk(b,-5,3,upper,null,null));
        check(budget.snapshot().misses()==3,"evicted chunk must be regenerated");

        rejects(memo,new NoiseTerrain(name,seed+1),low);
        rejects(memo,new NoiseTerrain("minecraft:large_biomes",seed),low);
        if(args.length==2) hook(Path.of(args[0]),Path.of(args[1]));
        System.out.println("stock noise memo: raw blocks, heights and ordered marks exact; budget, seed and bypass verified");
    }

    private static void hook(Path surfacesFile,Path carversFile) throws Exception {
        var surfaces=SurfaceAssets.open(surfacesFile);
        var carvers=CarverAssets.open(carversFile);
        var source=ClimateBiomeSource.read(Map.of("type","multi_noise","preset","minecraft:overworld"));
        var level=new NoiseTerrain.Level(-64,32);
        long seed=4213L;
        String settings="minecraft:overworld";
        var memo=new StockNoiseMemo(settings,seed,2<<20);
        var cached=new CarverTerrain(surfaces,carvers,settings,seed,source,null,null).withNoiseMemo(memo);
        var control=new CarverTerrain(surfaces,carvers,settings,seed,source,null,null);
        var reused=FreshWorldTerrain.withoutStructures(settings,seed,level,source,surfaces,carvers).withNoiseMemo(memo);
        var freshControl=FreshWorldTerrain.withoutStructures(settings,seed,level,source,surfaces,carvers);
        for(int x:List.of(-5,-4,-5)) {
            exact(control.chunk(x,3,level),cached.chunk(x,3,level));
            var body=reused.filteredTerrain(new ChunkPos(x,3),null);
            exact(freshControl.filteredTerrain(new ChunkPos(x,3),null),body);
        }
        check(memo.snapshot().hits()==4&&memo.snapshot().misses()==2,"surface path did not reuse pure terrain");
    }

    private static void rejects(StockNoiseMemo memo,NoiseTerrain terrain,NoiseTerrain.Level level) {
        try {
            memo.chunk(terrain,0,0,level,null,null);
            throw new AssertionError("foreign world was allowed");
        } catch(IllegalArgumentException expected) {
            check(expected.getMessage().contains("another generator"),"unexpected validation failure");
        }
    }

    private static byte[] exact(NoiseTerrain.Chunk before,NoiseTerrain.Chunk after) throws Exception {
        byte[] golden=bytes(before);
        if(!Arrays.equals(golden,bytes(after))) throw new AssertionError("chunk bytes differ");
        return golden;
    }

    private static byte[] bytes(NoiseTerrain.Chunk chunk) throws Exception {
        var result=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(result)) { TerrainOracle.writeChunk(chunk,out); }
        return result.toByteArray();
    }

    private static void check(boolean value,String reason) {
        if(!value) throw new AssertionError(reason);
    }
}
