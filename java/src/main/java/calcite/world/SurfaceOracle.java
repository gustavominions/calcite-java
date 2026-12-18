package calcite.world;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class SurfaceOracle {
    private static final int MAX_VALUES=1<<22;
    private SurfaceOracle() {}
    private record Task(int x,int z) {}

    public static TerrainOracle.Result run(Map<?,?> in,List<byte[]> blobs,SurfaceAssets assets) throws IOException {
        if(!blobs.isEmpty()) throw new IllegalArgumentException("`surface` takes no blobs");
        long seed;
        try { seed=Long.parseLong(SurfaceAssets.text(in.get("seed"))); }
        catch(NumberFormatException bad) { throw new IllegalArgumentException("`seed` must be a decimal 64-bit integer"); }
        String setting=SurfaceAssets.text(in.get("settings"));
        // Reject malformed dimensions/settings before treating source and rules as codec candidates.
        assets.readSettings(setting);
        List<?> shape=ClimateRouter.list(in.get("level"));
        if(shape.size()!=2) throw new IllegalArgumentException("`level` must be [min_y, height]");
        var level=new NoiseTerrain.Level(SurfaceAssets.i(shape.get(0)),SurfaceAssets.i(shape.get(1)));
        List<?> ops=ClimateRouter.list(in.get("ops"));
        if((long)ops.size()*256*level.height()>MAX_VALUES)
            throw new IllegalArgumentException("the ops give more than "+MAX_VALUES+" values");
        var todo=new ArrayList<Task>();
        for(var value:ops) {
            var op=ClimateRouter.list(value);
            if(op.size()!=3 || !"surface".equals(op.getFirst())) throw new IllegalArgumentException("invalid surface op");
            todo.add(new Task(SurfaceAssets.i(op.get(1)),SurfaceAssets.i(op.get(2))));
        }
        if(in.containsKey("retrogen")) throw new IllegalArgumentException("`retrogen` is only for `carvers`");
        ClimateBiomeSource source;
        try { source=ClimateBiomeSource.read(in.get("source")); }
        catch(IllegalArgumentException bad) { return invalid("source"); }
        SurfaceTerrain built;
        try {
            if(in.containsKey("rule") && in.get("rule")==null) return invalid("rule");
            built=new SurfaceTerrain(assets,setting,seed,source,in.get("rule"));
        } catch(IllegalArgumentException bad) { return invalid("rule"); }
        var bytes=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(bytes)) {
            for(var step:todo) TerrainOracle.writeChunk(built.chunk(step.x,step.z,level),out);
        } catch(TerrainAquifer.Limit rejection) {
            return new TerrainOracle.Result(Map.of("exception",rejection.kind,"error",rejection.getMessage()),List.of());
        } catch(IndexOutOfBoundsException | IllegalArgumentException | NegativeArraySizeException | IllegalStateException | java.util.concurrent.CompletionException rejection) {
            return new TerrainOracle.Result(Map.of("exception",rejection.getClass().getSimpleName(),"error",rejection.getMessage()),List.of());
        }
        return new TerrainOracle.Result(Map.of(),List.of(bytes.toByteArray()));
    }

    private static TerrainOracle.Result invalid(String group) {
        return new TerrainOracle.Result(Map.of("invalid",group),List.of());
    }
}
