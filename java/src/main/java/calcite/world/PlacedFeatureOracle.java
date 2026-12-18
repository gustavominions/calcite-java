package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** An unadvertised slice of explicit placed features; refuses decoration or structured cases. */
public final class PlacedFeatureOracle {
    private PlacedFeatureOracle() {}

    public static TerrainOracle.Result run(Map<?,?> input,List<byte[]> blobs,SurfaceAssets surface,CarverAssets carvers,
                                           java.nio.file.Path factsPath) throws IOException {
        if(!blobs.isEmpty()) throw new IllegalArgumentException("`features` takes no blobs");
        var facts=FeatureFacts.open(factsPath);
        long seed=Long.parseLong(SurfaceAssets.text(input.get("seed")));
        String name=SurfaceAssets.text(input.get("settings"));
        var shape=ClimateRouter.list(input.get("level"));
        var level=new NoiseTerrain.Level(SurfaceAssets.i(shape.get(0)),SurfaceAssets.i(shape.get(1)));
        var settings=surface.readSettings(name);
        var generation=new CarverProviders.Bounds(Math.max(level.minY(),settings.minY()),Math.min(level.height(),settings.height()),settings.sea());
        if(Boolean.TRUE.equals(input.get("shared"))||Boolean.TRUE.equals(input.get("final")))
            throw new UnsupportedOperationException("feature region sharing not yet ported");
        var operations=ClimateRouter.list(input.get("ops"));
        if(operations.size()>64||(long)operations.size()*9*256*level.height()>4_194_304L)
            throw new IllegalArgumentException("feature region block budget exceeded");
        ClimateBiomeSource source;
        try { source=ClimateBiomeSource.read(input.get("source")); }
        catch(IllegalArgumentException bad) { return invalid("source"); }
        var placed=new PlacedBlockFeature(input.get("feature"),facts,generation);
        var terrain=new CarverTerrain(surface,carvers,name,seed,source,null,null);
        var biomes=source.resolver(new ClimateRouter(name,seed));
        var bytes=new ByteArrayOutputStream();
        var terrainChunks=new HashMap<ChunkPos,NoiseTerrain.Chunk>();
        try(var out=new DataOutputStream(bytes)) {
            for(var raw:operations) {
                var op=ClimateRouter.list(raw);
                if(op.size()!=7||!"place".equals(op.getFirst())) throw new UnsupportedOperationException("feature slice needs explicit place operations");
                int cx=SurfaceAssets.i(op.get(1)),cz=SurfaceAssets.i(op.get(2));
                var center=new Pos(SurfaceAssets.i(op.get(3)),SurfaceAssets.i(op.get(4)),SurfaceAssets.i(op.get(5)));
                long local=Long.parseLong(SurfaceAssets.text(op.get(6)));
                var chunks=new ArrayList<FeatureRegion.Chunk>();
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    var k=new ChunkPos(cx+dx,cz+dz);
                    chunks.add(new FeatureRegion.Chunk(terrainChunks.computeIfAbsent(k,p->terrain.chunk(p.x(),p.z(),level))));
                }
                var region=new FeatureRegion(cx,cz,facts,chunks,seed,biomes);
                var rng=WorldgenRandom.xoroshiro(0L); rng.setSeed(local);
                placed.place(region,rng,center);
                region.emit(out);
            }
        } catch(FeatureRegion.OutOfRegion bad) {
            return new TerrainOracle.Result(Map.of("exception","ReportedException","error",bad.getMessage()),List.of());
        } catch(IllegalStateException|IndexOutOfBoundsException bad) {
            return new TerrainOracle.Result(Map.of("exception",bad.getClass().getSimpleName(),"error",bad.getMessage()),List.of());
        }
        return new TerrainOracle.Result(Map.of(),List.of(bytes.toByteArray()));
    }

    private static TerrainOracle.Result invalid(String part) {
        return new TerrainOracle.Result(Map.of("invalid",part),List.of());
    }
}
