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
import java.util.function.Supplier;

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
        return run(input,surface,carvers,facts,null,()->null);
    }

    static TerrainOracle.Result run(Map<?,?> input,SurfaceAssets surface,CarverAssets carvers,FeatureFacts facts,
                                    StockWorldGeneration.Structures assets,Supplier<StockStructureTemplates> templates) throws IOException {
        long seed=Long.parseLong(SurfaceAssets.text(input.get("seed")));
        String name=SurfaceAssets.text(input.get("settings"));
        var shape=ClimateRouter.list(input.get("level"));
        var level=new NoiseTerrain.Level(SurfaceAssets.i(shape.get(0)),SurfaceAssets.i(shape.get(1)));
        var settings=surface.readSettings(name);
        // Native Materials.gen is the noise shape, not the clipped world
        // used by bounds checks and by structure WorldGenerationContext.
        var generation=new CarverProviders.Bounds(settings.minY(),settings.height(),settings.sea());
        boolean shared=flag(input,"shared"),finalOnly=flag(input,"final");
        if(finalOnly&&!shared) throw new IllegalArgumentException("`final` needs `shared`");
        var operations=ClimateRouter.list(input.get("ops"));
        if(operations.size()>64||(long)operations.size()*9*256*level.height()>8_388_608L)
            throw new IllegalArgumentException("feature region block budget exceeded");
        ClimateBiomeSource source;
        try { source=ClimateBiomeSource.read(input.get("source")); }
        catch(IllegalArgumentException bad) { return invalid("source"); }
        boolean structured=operations.stream().anyMatch(o->o instanceof List<?> list&&!list.isEmpty()
                &&"structured".equals(list.getFirst()));
        if(structured&&assets==null)throw new UnsupportedOperationException("structured decoration requires stock templates");
        var structuredTerrain=structured?FreshWorldTerrain.withStructures(name,seed,level,source,surface,carvers,
                assets.assets(),assets.pools()):null;
        PlacedBlockFeature placed;
        try {
            placed=input.containsKey("feature")
                    ?PlacedBlockFeature.withTemplateSource(input.get("feature"),facts,generation,templates):null;
        } catch(FeaturePredicates.UnknownFluid invalidHolder) {
            return invalid("feature");
        }
        var terrain=new CarverTerrain(surface,carvers,name,seed,source,null,null);
        var router=new ClimateRouter(name,seed);
        var biomes=source.resolver(router);
        var retainedBiomes=shared&&source.possibleBiomes().size()!=1?new DetachedFeatureBiomes(biomes,level,seed):null;
        var bytes=new ByteArrayOutputStream();
        var terrainChunks=new HashMap<ChunkPos,NoiseTerrain.Chunk>();
        var beardedChunks=new HashMap<ChunkPos,NoiseTerrain.Chunk>();
        var retained=new HashMap<ChunkPos,FeatureRegion.Chunk>();
        var changes=new ArrayList<FeatureRegion.Poi>();
        try(var out=new DataOutputStream(bytes)) {
            StockDecorator stock=null;
            for(var raw:operations) {
                var op=ClimateRouter.list(raw);
                boolean place=op.size()==7&&"place".equals(op.getFirst());
                boolean withStructures=op.size()==3&&"structured".equals(op.getFirst());
                if(!place&&!withStructures&&!(op.size()==3&&"decorate".equals(op.getFirst())))
                    throw new UnsupportedOperationException("unknown feature operation");
                int cx=SurfaceAssets.i(op.get(1)),cz=SurfaceAssets.i(op.get(2));
                var centerChunk=new ChunkPos(cx,cz);
                var biomeView=retainedBiomes==null?null:retainedBiomes.capture(centerChunk);
                SurfaceTerrain.QuartLookup quartLookup=biomeView==null?null:biomeView::at;
                var chunks=new ArrayList<FeatureRegion.Chunk>();
                java.util.function.Function<ChunkPos,NoiseTerrain.Chunk> generate=withStructures
                        ?p->structuredTerrain.decorationTerrain(p,quartLookup)
                        :quartLookup==null?p->terrain.chunk(p.x(),p.z(),level)
                        :p->terrain.decorationChunk(p.x(),p.z(),level,null,quartLookup);
                var base=withStructures?beardedChunks:terrainChunks;
                for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                    var k=new ChunkPos(cx+dx,cz+dz);
                    if(shared) chunks.add(retained.computeIfAbsent(k,p->{
                        var chunk=new FeatureRegion.Chunk(generate.apply(p));
                        if(retainedBiomes!=null)retainedBiomes.retain(p,biomeView);
                        return chunk;
                    }));
                    else chunks.add(new FeatureRegion.Chunk(base.computeIfAbsent(k,generate)));
                }
                var region=(biomeView==null?new FeatureRegion(cx,cz,facts,chunks,seed,biomes,surface,settings.sea(),settings.height(),settings.legacy())
                        :FeatureRegion.withRetainedBiomes(cx,cz,facts,chunks,seed,biomeView::at,surface,settings.sea(),settings.height(),settings.legacy()))
                        .withSkyLight(!name.equals("minecraft:nether")&&!name.equals("minecraft:end"));
                if(retainedBiomes!=null)region.withBlockBiomes(retainedBiomes::blockAt);
                if(place) {
                    if(placed==null) throw new IllegalStateException("no feature");
                    var center=new Pos(SurfaceAssets.i(op.get(3)),SurfaceAssets.i(op.get(4)),SurfaceAssets.i(op.get(5)));
                    var rng=WorldgenRandom.xoroshiro(0L); rng.setSeed(Long.parseLong(SurfaceAssets.text(op.get(6))));
                    placed.place(region,rng,center);
                } else {
                    if(stock==null) stock=StockDecorator.withTemplateSource(facts,source,router,generation,templates);
                    try {
                        var placement=withStructures?structuredTerrain.detachedPlacement(centerChunk,assets.templates(),facts,region,stock.catalog()):null;
                        java.util.function.IntConsumer atStep=placement==null?step->{}:placement::step;
                        if(biomeView==null)stock.decorate(region,cx,cz,seed,atStep);
                        else stock.place(region,cx,cz,seed,biomeView.present(),atStep);
                    } catch(FeatureRegion.OutOfRegion|TreeDecoration.EmptySpread|IllegalStateException|IndexOutOfBoundsException failure) {
                        return new TerrainOracle.Result(Map.of("exception","ReportedException","error","Biome decoration"),List.of());
                    }
                }
                if(finalOnly) changes.addAll(region.poiChanges());
                else region.emit(out,withStructures);
            }
            if(finalOnly) writeFinal(out,retained,changes,structured);
        } catch(TreeDecoration.EmptySpread bad) {
            return new TerrainOracle.Result(Map.of("exception","IllegalArgumentException","error",bad.getMessage()),List.of());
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

    private static void writeFinal(DataOutputStream out,Map<ChunkPos,FeatureRegion.Chunk> world,List<FeatureRegion.Poi> changes,
                                   boolean structured)
            throws IOException {
        var order=world.entrySet().stream().sorted(Map.Entry.comparingByKey(Comparator.comparingInt(ChunkPos::z)
                .thenComparingInt(ChunkPos::x))).toList();
        out.writeInt(order.size());
        for(var entry:order) {
            out.writeInt(entry.getKey().x());
            out.writeInt(entry.getKey().z());
            entry.getValue().emit(out,structured);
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
