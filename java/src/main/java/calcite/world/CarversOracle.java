package calcite.world;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;

/** Detached frame boundary for the carvers stage, not wired into the distributed adapter yet. */
public final class CarversOracle {
    private static final int MAX_VALUES=1<<22;
    private CarversOracle() {}
    private record Step(int x,int z) {}

    public static TerrainOracle.Result run(Map<?,?> in,List<byte[]> blobs,SurfaceAssets surfaces,CarverAssets assets) throws IOException {
        if(!blobs.isEmpty()) throw new IllegalArgumentException("`carvers` takes no blobs");
        long seed;
        try { seed=Long.parseLong(SurfaceAssets.text(in.get("seed"))); }
        catch(NumberFormatException bad) { throw new IllegalArgumentException("`seed` must be a decimal 64-bit integer"); }
        String setting=SurfaceAssets.text(in.get("settings"));
        surfaces.readSettings(setting);
        var shape=ClimateRouter.list(in.get("level"));
        if(shape.size()!=2) throw new IllegalArgumentException("`level` must be [min_y, height]");
        var level=new NoiseTerrain.Level(SurfaceAssets.i(shape.get(0)),SurfaceAssets.i(shape.get(1)));
        var ops=ClimateRouter.list(in.get("ops"));
        if((long)ops.size()*256*level.height()>MAX_VALUES) throw new IllegalArgumentException("the ops exceed block budget");
        var steps=new ArrayList<Step>();
        for(var value:ops) {
            var op=ClimateRouter.list(value);
            if(op.size()!=3 || !"carve".equals(op.getFirst())) throw new IllegalArgumentException("invalid carve op");
            steps.add(new Step(SurfaceAssets.i(op.get(1)),SurfaceAssets.i(op.get(2))));
        }
        ClimateBiomeSource source;
        try { source=ClimateBiomeSource.read(in.get("source")); }
        catch(IllegalArgumentException bad) { return invalid("source"); }
        if(in.containsKey("rule")&&in.get("rule")==null) return invalid("rule");
        CarverTerrain terrain;
        try { terrain=new CarverTerrain(surfaces,assets,setting,seed,source,in.get("rule"),in.get("carvers")); }
        catch(CarverTerrain.Invalid bad) { return invalid(bad.group); }
        if(in.containsKey("carvers")&&in.get("carvers")==null) return invalid("carvers");
        var retro=in.containsKey("retrogen")?ChunkRetrogen.read(in.get("retrogen"),level):null;
        var bytes=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(bytes)) {
            for(var step:steps) TerrainOracle.writeChunk(retro==null?terrain.chunk(step.x,step.z,level)
                    :terrain.retrogen(step.x,step.z,level,retro),out);
        } catch(TerrainAquifer.Limit bad) {
            return new TerrainOracle.Result(Map.of("exception",bad.kind,"error",bad.getMessage()),List.of());
        } catch(IndexOutOfBoundsException|IllegalArgumentException|NegativeArraySizeException|IllegalStateException|CompletionException bad) {
            return new TerrainOracle.Result(Map.of("exception",bad.getClass().getSimpleName(),"error",bad.getMessage()),List.of());
        }
        return new TerrainOracle.Result(Map.of(),List.of(bytes.toByteArray()));
    }

    private static TerrainOracle.Result invalid(String group) {
        return new TerrainOracle.Result(Map.of("invalid",group),List.of());
    }
}
