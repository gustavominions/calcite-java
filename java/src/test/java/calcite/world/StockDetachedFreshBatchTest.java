package calcite.world;

import calcite.wire.NbtCodec.*;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Main-classpath-only proof of the opt-in pure owner capability. No save or ticket owner. */
public final class StockDetachedFreshBatchTest {
    private static final String WORLD="minecraft:overworld";

    public static void main(String[] args)throws Exception {
        String[] keys={"CALCITE_TEST_SURFACE_ASSETS","CALCITE_TEST_CARVER_ASSETS","CALCITE_TEST_FEATURE_FACTS",
                "CALCITE_TEST_STRUCTURE_ASSETS","CALCITE_TEST_VANILLA_BUNDLE"};
        for(var key:keys)if(System.getenv(key)==null){
            System.out.println("missing optional stock asset "+key);
            System.exit(77);
        }
        var surfaces=SurfaceAssets.open(asset(keys[0]));
        var carvers=CarverAssets.open(asset(keys[1]));
        var facts=asset(keys[2]);var bundle=asset(keys[4]);
        var structures=new StockWorldGeneration.Structures(StructureAssets.open(asset(keys[3])),
                JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle));
        var owner=StockWorldGeneration.open(settings(false),WORLD,surfaces,carvers,facts,structures);
        var centers=List.of(new ChunkPos(-3,-1),new ChunkPos(-2,-1));
        for(var bad:List.of(List.of(centers.getFirst()),List.of(centers.getFirst(),centers.getFirst()),
                List.of(new ChunkPos(-3,-1),new ChunkPos(2,-1)),
                List.of(new ChunkPos((30_000_000>>4)-2,0),new ChunkPos((30_000_000>>4)-1,0))))
            check(owner.beginFreshBatch(bad).isEmpty(),"invalid batch shape accepted");
        var noTemplates=StockWorldGeneration.open(settings(false),WORLD,surfaces,carvers,facts,null);
        check(noTemplates.beginFreshBatch(centers).isEmpty(),"batch without templates accepted");
        var withStructures=StockWorldGeneration.open(settings(true),WORLD,surfaces,carvers,facts,structures);
        check(withStructures.beginFreshBatch(centers).isEmpty(),"structured generation batch accepted");

        var ticks=codec();var times=new LinkedHashMap<ChunkPos,Long>();
        times.put(centers.get(0),513L);times.put(centers.get(1),789L);
        var engine=owner.beginFreshBatch(centers).orElseThrow();
        try {
            engine.generate(ticks,Map.of(centers.getFirst(),513L),(p,v)->{throw new AssertionError("invalid input emitted");});
            throw new AssertionError("missing game time accepted");
        }catch(IllegalArgumentException expected){}
        var actual=new LinkedHashMap<ChunkPos,FreshStockLighting.Generated>();
        engine.generate(ticks,times,(p,v)->{
            if(!centers.contains(p)||actual.putIfAbsent(p,v)!=null)throw new AssertionError("wrong detached output");
        });
        check(actual.keySet().equals(times.keySet())&&actual.keySet().iterator().next().equals(centers.getFirst()),
                "missing result or wrong first center");
        for(var center:centers) {
            var ordinary=owner.begin(center);
            while(ordinary.advance()){}
            var expected=FreshStockLighting.finish(center,ordinary.take().orElseThrow(),owner.sky(),ticks,times.get(center));
            same(center,owner.level(),expected,actual.get(center));
        }
        try {
            engine.generate(ticks,times,(p,v)->{throw new AssertionError("used capability emitted");});
            throw new AssertionError("used engine restarted");
        }catch(IllegalStateException expected){}
        System.out.println("Main-classpath pure stock batch: 2/2 raw packets/terrain/entity/POI/ticks exact; invalid inputs and reuse rejected");
    }

    private static void same(ChunkPos at,NoiseTerrain.Level l,FreshStockLighting.Generated a,
                             FreshStockLighting.Generated b)throws Exception {
        check(Arrays.equals(a.full().packet().encode(),b.full().packet().encode())
                &&Arrays.equals(a.document().bytes(),b.document().bytes())
                &&a.full().ticks().equals(b.full().ticks())
                &&a.entities().equals(b.entities())&&a.pois().equals(b.pois())
                &&Arrays.equals(ChunkSidecarNbt.write(EntityChunkData.writeCurrent(at,a.entities())),
                    ChunkSidecarNbt.write(EntityChunkData.writeCurrent(at,b.entities())))
                &&Arrays.equals(ChunkSidecarNbt.write(PoiChunkData.writeCurrent(new PoiChunkData.Chunk(
                    l.minY()>>4,l.height()>>4,a.pois()))),
                    ChunkSidecarNbt.write(PoiChunkData.writeCurrent(new PoiChunkData.Chunk(
                    l.minY()>>4,l.height()>>4,b.pois())))),"batch differs at "+at);
    }

    private static Path asset(String key){return Path.of(System.getenv(key));}

    private static CompoundTag settings(boolean structures) {
        var source=new CompoundTag(Map.of("type",new StringTag("minecraft:multi_noise"),"preset",new StringTag(WORLD)));
        var generator=new CompoundTag(Map.of("type",new StringTag("minecraft:noise"),"settings",new StringTag(WORLD),"biome_source",source));
        var stem=new CompoundTag(Map.of("type",new StringTag(WORLD),"generator",generator));
        return new CompoundTag(Map.of("seed",new LongTag(42),"generate_structures",new ByteTag((byte)(structures?1:0)),
                "dimensions",new CompoundTag(Map.of(WORLD,stem))));
    }

    private static SavedChunkTicks codec() {
        var blocks=VanillaWorldRegistries.v26_4_1();
        return new SavedChunkTicks(new SavedChunkTicks.Names() {
            public String name(int id) {
                var text=blocks.commandText(id);int n=text.indexOf('[');return n<0?text:text.substring(0,n);
            }
            public int id(String key){return blocks.blockStates().decode(new StringTag(key));}
        },new SavedChunkTicks.Names() {
            public String name(int id){return switch(id){case 1->"minecraft:water";case 2->"minecraft:lava";
                default->throw new IllegalArgumentException("unknown fluid tick");};}
            public int id(String key){return switch(key){case "minecraft:water"->1;case "minecraft:lava"->2;
                default->throw new IllegalArgumentException("unknown fluid tick");};}
        });
    }

    private static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
}
