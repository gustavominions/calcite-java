package calcite.world;

import calcite.runtime.TicketedStockChunks;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The ticket interface, List and Collection calls must keep the same detached saved inputs. */
public final class StockSavedNeighborDispatchTest {
    private static final ChunkPos CENTER=new ChunkPos(64,0);
    private static final ChunkPos NEIGHBOR=new ChunkPos(65,0);
    private static final String BIOME="minecraft:end_barrens";
    private static final int MARKER=SurfaceAssets.state("minecraft:diamond_block");

    public static void main(String[] args)throws Exception {
        String surface=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        String carver=System.getenv("CALCITE_TEST_CARVER_ASSETS");
        String facts=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(surface==null||carver==null||facts==null) {
            StandaloneSkip.missing("CALCITE_TEST_SURFACE_ASSETS, CALCITE_TEST_CARVER_ASSETS, CALCITE_TEST_FEATURE_FACTS");
            return;
        }
        var surfaces=SurfaceAssets.open(Path.of(surface));
        var carvers=CarverAssets.open(Path.of(carver));
        var generator=StockWorldGeneration.open(settings("minecraft:the_end","minecraft:end"),
                "minecraft:the_end",surfaces,carvers,Path.of(facts),null,
                new SavedChunkFeed.Dimension(0,1,false));
        var saved=marked(NEIGHBOR,0);
        var docs=List.of(saved);
        byte[] original=saved.bytes();

        var expected=finish(generator.begin(CENTER,(Collection<ChunkNbtDocument>)docs));
        check(marker(expected,NEIGHBOR)==MARKER,"Collection path lost saved neighbor");
        // This is the overload used by TicketedStockChunks' normal worker.
        TicketedStockChunks.Generate worker=generator;
        var actual=finish(worker.begin(CENTER,docs));
        check(marker(actual,NEIGHBOR)==MARKER,"ticket worker ignored saved neighbor");
        same(expected,actual);
        var directList=finish(generator.begin(CENTER,docs));
        same(expected,directList);
        var fresh=finish(worker.begin(CENTER,List.of()));
        check(marker(fresh,NEIGHBOR)!=MARKER,"saved marker did not distinguish fresh generation");
        check(Arrays.equals(original,saved.bytes()),"generation mutated detached saved input");
        try {
            worker.begin(CENTER,List.of(saved,saved));
            throw new AssertionError("duplicate saved neighbors were ignored");
        } catch(IllegalArgumentException expectedDuplicate) {
            check(expectedDuplicate.getMessage().contains("duplicate saved generation neighbor"),"unexpected duplicate failure");
        }

        var overworld=StockWorldGeneration.open(settings("minecraft:overworld","minecraft:overworld"),
                "minecraft:overworld",surfaces,carvers,Path.of(facts),null,
                new SavedChunkFeed.Dimension(-64,5,true));
        var old=marked(CENTER,-4);
        var meta=new LinkedHashMap<String,Tag>(old.tag().children());
        meta.put("status",new StringTag("minecraft:noise_biomes"));
        meta.put("retrogen",new CompoundTag(Map.of(
                "has_below_zero_retrogen",new ByteTag((byte)1),
                "target_status",new StringTag("minecraft:full"),
                "statuses_to_rerun",new ListTag(8,List.of(new StringTag("minecraft:terrain"),
                        new StringTag("minecraft:features"))))));
        var proto=old.withTag(new CompoundTag(meta));
        check(LegacyProtoCompletion.supported(proto),"test proto is outside the supported resume path");
        var resumeDocs=List.of(proto,marked(NEIGHBOR,-4));
        TicketedStockChunks.Generate resumeWorker=overworld;
        var resumed=finish(resumeWorker.resume(CENTER,resumeDocs));
        check(marker(resumed,CENTER)==MARKER && marker(resumed,NEIGHBOR)==MARKER,
                "resume ignored preserved above-zero blocks or saved neighbor");
        same(finish(overworld.begin(CENTER,(Collection<ChunkNbtDocument>)resumeDocs)),resumed);
        System.out.println("Saved generation dispatch: List/interface/Collection exact, fresh differs, supported resume preserves saved blocks");
    }

    private static CompoundTag settings(String dimension,String noise) {
        return new CompoundTag(Map.of("seed",new LongTag(42),
                "generate_structures",new ByteTag((byte)0),
                "dimensions",new CompoundTag(Map.of(dimension,new CompoundTag(Map.of(
                        "type",new StringTag(dimension),
                        "generator",new CompoundTag(Map.of("type",new StringTag("minecraft:noise"),
                                "settings",new StringTag(noise),
                                "biome_source",new CompoundTag(Map.of(
                                        "type",new StringTag("minecraft:fixed"),"biome",new StringTag(BIOME)))))))))));
    }

    private static ChunkNbtDocument marked(ChunkPos pos,int minSection) {
        var registry=VanillaWorldRegistries.v26_4_1();
        var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.blockStates().size(),MARKER);
        var quarts=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,registry.biomes().size(),
                registry.biomes().decode(new StringTag(BIOME)));
        return ChunkNbtDocument.createFull(pos,minSection).withSection(ChunkSectionNbt.create(0)
                .withPalette(RuntimePalette.Kind.BLOCK_STATES,registry.blockStates(),blocks)
                .withPalette(RuntimePalette.Kind.NOISE_BIOMES,registry.biomes(),quarts));
    }

    private static Map<ChunkPos,FreshStockDecoration.Column> finish(StockWorldGeneration.Cohort c) {
        while(c.advance()) {}
        return c.take().orElseThrow();
    }

    private static int marker(Map<ChunkPos,FreshStockDecoration.Column> columns,ChunkPos at) {
        return columns.get(at).terrain().column().block(8,8,8);
    }

    private static void same(Map<ChunkPos,FreshStockDecoration.Column> a,
                             Map<ChunkPos,FreshStockDecoration.Column> b) {
        check(a.keySet().equals(b.keySet()),"different halo");
        for(var pos:a.keySet()) {
            var ac=a.get(pos); var bc=b.get(pos);
            var aw=ac.terrain().column(); var bw=bc.terrain().column();
            check(aw.minY()==bw.minY()&&aw.maxYExclusive()==bw.maxYExclusive(),"different bounds");
            for(int y=aw.minY();y<aw.maxYExclusive();y++) for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                check(aw.block(x,y,z)==bw.block(x,y,z),"different saved block");
                check(aw.biome(x,y,z)==bw.biome(x,y,z),"different saved block biome");
            }
            var aq=ac.terrain().noiseBiomes(); var bq=bc.terrain().noiseBiomes();
            check(aq.size()==bq.size(),"different noise biome section count");
            for(int i=0;i<aq.size();i++) check(Arrays.equals(aq.get(i).palette(),bq.get(i).palette())
                    && Arrays.equals(aq.get(i).data(),bq.get(i).data()),"different packed noise biomes");
            for(var kind:WorldChunk.Heightmap.values())
                check(Arrays.equals(aw.heightWords(kind),bw.heightWords(kind)),"different heightmaps");
            check(ac.terrain().postProcessing().equals(bc.terrain().postProcessing())&&ac.ticks().equals(bc.ticks())
                    &&ac.structures().equals(bc.structures())&&ac.blockEntities().equals(bc.blockEntities())
                    &&ac.entities().equals(bc.entities())&&ac.pois().equals(bc.pois()),"different halo handoff");
        }
    }

    private static void check(boolean condition,String message) {
        if(!condition)throw new AssertionError(message);
    }
}
