package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** An unadvertised slice of explicit features and stock unstructured biome decoration. */
public final class PlacedFeatureOracle {
    private PlacedFeatureOracle() {}

    public static TerrainOracle.Result run(Map<?,?> input,List<byte[]> blobs,SurfaceAssets surface,CarverAssets carvers,
                                           java.nio.file.Path factsPath) throws IOException {
        if(!blobs.isEmpty()) throw new IllegalArgumentException("`features` takes no blobs");
        return run(input,surface,carvers,FeatureFacts.open(factsPath));
    }

    static TerrainOracle.Result run(Map<?,?> input,SurfaceAssets surface,CarverAssets carvers,
                                    FeatureFacts facts) throws IOException {
        long seed=Long.parseLong(SurfaceAssets.text(input.get("seed")));
        String name=SurfaceAssets.text(input.get("settings"));
        var shape=ClimateRouter.list(input.get("level"));
        var level=new NoiseTerrain.Level(SurfaceAssets.i(shape.get(0)),SurfaceAssets.i(shape.get(1)));
        var settings=surface.readSettings(name);
        var generation=new CarverProviders.Bounds(Math.max(level.minY(),settings.minY()),Math.min(level.height(),settings.height()),settings.sea());
        boolean shared=flag(input,"shared"),finalOnly=flag(input,"final");
        if(finalOnly&&!shared) throw new IllegalArgumentException("`final` needs `shared`");
        var operations=ClimateRouter.list(input.get("ops"));
        if(operations.size()>64||(long)operations.size()*9*256*level.height()>4_194_304L)
            throw new IllegalArgumentException("feature region block budget exceeded");
        ClimateBiomeSource source;
        try { source=ClimateBiomeSource.read(input.get("source")); }
        catch(IllegalArgumentException bad) { return invalid("source"); }
        if(shared&&source.possibleBiomes().size()!=1)
            throw new UnsupportedOperationException("retained noise-biome fallback is not yet ported for mixed shared regions");
        var placed=input.containsKey("feature")?new PlacedBlockFeature(input.get("feature"),facts,generation):null;
        var terrain=new CarverTerrain(surface,carvers,name,seed,source,null,null);
        var router=new ClimateRouter(name,seed);
        var biomes=source.resolver(router);
        var bytes=new ByteArrayOutputStream();
        var terrainChunks=new HashMap<ChunkPos,NoiseTerrain.Chunk>();
        var retained=new HashMap<ChunkPos,FeatureRegion.Chunk>();
        var changes=new ArrayList<FeatureRegion.Poi>();
        try(var out=new DataOutputStream(bytes)) {
            StockDecorator stock=null;
            for(var raw:operations) {
                var op=ClimateRouter.list(raw);
                boolean place=op.size()==7&&"place".equals(op.getFirst());
                if(!place&&!(op.size()==3&&"decorate".equals(op.getFirst())))
                    throw new UnsupportedOperationException("structured feature generation is not yet ported");
                int cx=SurfaceAssets.i(op.get(1)),cz=SurfaceAssets.i(op.get(2));
                var chunks=new ArrayList<FeatureRegion.Chunk>();
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    var k=new ChunkPos(cx+dx,cz+dz);
                    if(shared) chunks.add(retained.computeIfAbsent(k,p->new FeatureRegion.Chunk(terrain.chunk(p.x(),p.z(),level))));
                    else chunks.add(new FeatureRegion.Chunk(terrainChunks.computeIfAbsent(k,p->terrain.chunk(p.x(),p.z(),level))));
                }
                var region=new FeatureRegion(cx,cz,facts,chunks,seed,biomes,surface,settings.sea(),settings.height())
                        .withSkyLight(!settings.name().equals("minecraft:nether")&&!settings.name().equals("minecraft:end"));
                if(place) {
                    if(placed==null) throw new IllegalStateException("no feature");
                    var center=new Pos(SurfaceAssets.i(op.get(3)),SurfaceAssets.i(op.get(4)),SurfaceAssets.i(op.get(5)));
                    var rng=WorldgenRandom.xoroshiro(0L); rng.setSeed(Long.parseLong(SurfaceAssets.text(op.get(6))));
                    placed.place(region,rng,center);
                } else {
                    if(stock==null) stock=new StockDecorator(facts,source,router,generation);
                    stock.decorate(region,cx,cz,seed);
                }
                if(finalOnly) changes.addAll(region.poiChanges());
                else region.emit(out);
            }
            if(finalOnly) writeFinal(out,retained,changes);
        } catch(FeatureRegion.OutOfRegion bad) {
            return new TerrainOracle.Result(Map.of("exception","ReportedException","error",bad.getMessage()),List.of());
        } catch(IllegalStateException|IndexOutOfBoundsException bad) {
            return new TerrainOracle.Result(Map.of("exception",bad.getClass().getSimpleName(),"error",bad.getMessage()),List.of());
        }
        return new TerrainOracle.Result(Map.of(),List.of(bytes.toByteArray()));
    }

    private static boolean flag(Map<?,?> args,String name) {
        return args.containsKey(name)&&SurfaceAssets.bool(args.get(name));
    }

    private static void writeFinal(DataOutputStream out,Map<ChunkPos,FeatureRegion.Chunk> world,List<FeatureRegion.Poi> changes)
            throws IOException {
        var order=world.entrySet().stream().sorted(Map.Entry.comparingByKey(Comparator.comparingInt(ChunkPos::z)
                .thenComparingInt(ChunkPos::x))).toList();
        out.writeInt(order.size());
        for(var entry:order) {
            out.writeInt(entry.getKey().x());
            out.writeInt(entry.getKey().z());
            entry.getValue().emit(out);
        }
        changes.sort(Comparator.comparingInt((FeatureRegion.Poi p)->p.pos().x()).thenComparingInt(p->p.pos().y())
                     .thenComparingInt(p->p.pos().z()).thenComparingInt(FeatureRegion.Poi::before).thenComparingInt(FeatureRegion.Poi::after));
        out.writeInt(changes.size());
        for(var poi:changes) {
            out.writeInt(poi.pos().x()); out.writeInt(poi.pos().y()); out.writeInt(poi.pos().z());
            out.writeInt(poi.before()); out.writeInt(poi.after());
        }
    }

    private static TerrainOracle.Result invalid(String part) {
        return new TerrainOracle.Result(Map.of("invalid",part),List.of());
    }
}
