package calcite.world;

import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;

public final class SculkPendingHandoffTest {
    private static void pendingOrder(FeatureFacts facts,SurfaceAssets surface,FlatWorldSettings settings,NoiseTerrain.Level level){
        var base=settings.terrain(level,true);
        var chunks=new ArrayList<FeatureRegion.Chunk>();for(int i=0;i<9;i++)chunks.add(new FeatureRegion.Chunk(base));
        var region=FeatureRegion.withRetainedBiomes(0,0,facts,chunks,42L,(x,y,z)->"minecraft:deep_dark",surface,-63,384);
        int sculk=SurfaceAssets.state("minecraft:sculk_catalyst"),air=SurfaceAssets.state("minecraft:air");
        var expected=new HashMap<FeatureRegion.Pos,Boolean>();
        var cells=new ArrayList<FeatureRegion.Pos>();
        for(int i=0;i<31;i++){
            var p=new FeatureRegion.Pos(i%16,2+(i/16),i%13);
            cells.add(p);region.set(p,sculk,2);expected.put(p,true);
        }
        for(int i=0;i<15;i+=2){var p=cells.get(i);region.set(p,air,2);expected.remove(p);}
        for(int i=0;i<9;i+=2){var p=cells.get(i);region.set(p,sculk,2);expected.put(p,true);}
        var copy=HashMap.<FeatureRegion.Pos,Boolean>newHashMap(expected.size());
        for(var p:expected.keySet())copy.put(p,true);
        var order=HashSet.<FeatureRegion.Pos>newHashSet(Math.max(12,copy.size()));order.addAll(copy.keySet());
        var markers=FeatureRegion.blockEntityTags(chunks.get(4));
        assert markers.stream().map(m->new FeatureRegion.Pos(((IntTag)m.children().get("x")).value(),
                ((IntTag)m.children().get("y")).value(),((IntTag)m.children().get("z")).value())).toList().equals(List.copyOf(order));
        var chest=new FeatureRegion.Pos(0,10,0);
        region.set(chest,SurfaceAssets.state("minecraft:chest"),2);
        region.lootChest(chest,"minecraft:chests/spawn_bonus_chest",1L);
        var mixed=HashSet.<FeatureRegion.Pos>newHashSet(Math.max(12,copy.size()));
        mixed.addAll(copy.keySet());mixed.add(chest);
        var mixedTags=FeatureRegion.blockEntityTags(chunks.get(4));
        assert mixedTags.stream().map(m->new FeatureRegion.Pos(((IntTag)m.children().get("x")).value(),
                ((IntTag)m.children().get("y")).value(),((IntTag)m.children().get("z")).value())).toList().equals(List.copyOf(mixed));
        for(var tag:mixedTags){
            var m=tag.children();
            boolean real=new StringTag("minecraft:chest").equals(m.get("id"));
            assert new ByteTag((byte)(real?0:1)).equals(m.get("keepPacked"));
        }
        region.set(chest,air,2);
        assert markers.equals(FeatureRegion.blockEntityTags(chunks.get(4)));
    }
    public static void main(String[] args)throws Exception {
        var factsFile=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_FEATURE_FACTS")));
        var surface=SurfaceAssets.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_SURFACE_ASSETS"))));
        var facts=FeatureFacts.open(factsFile);
        // Real stock features of the fixed Deep Dark biome, with flat settings'
        // usual adjusted feature schedule. Small dimension limits terrain memory
        // while allowing the same registered sculk placement and persistence.
        var settings=new FlatWorldSettings(List.of(new FlatWorldSettings.Layer(2,"minecraft:deepslate")),
                "minecraft:deep_dark",List.of(),true,false);
        var level=new NoiseTerrain.Level(0,16);
        var center=new ChunkPos(80,81);
        var generatorSettings=new CompoundTag(Map.of("layers",new ListTag(10,List.of(new CompoundTag(Map.of(
                "height",new IntTag(2),"block",new StringTag("minecraft:deepslate"))))),
                "biome",new StringTag("minecraft:deep_dark"),"features",new ByteTag((byte)1)));
        var saveSettings=new CompoundTag(Map.of("seed",new LongTag(42),"generate_structures",new ByteTag((byte)0),
                "dimensions",new CompoundTag(Map.of("minecraft:overworld",new CompoundTag(Map.of(
                        "type",new StringTag("minecraft:overworld"),"generator",new CompoundTag(Map.of(
                        "type",new StringTag("minecraft:flat"),"settings",generatorSettings))))))));
        var generator=StockWorldGeneration.open(saveSettings,"minecraft:overworld",surface,null,factsFile,null,
                new SavedChunkFeed.Dimension(level.minY(),level.height()/16,true));
        var cohort=generator.begin(center);
        pendingOrder(facts,surface,settings,level);
        while(cohort.advance()){}
        var columns=cohort.take().orElseThrow();
        int found=0;
        Path folder=Files.createTempDirectory("sculk-pending-anvil");
        try{
            for(var entry:columns.entrySet()){
                var pos=entry.getKey();var body=entry.getValue();
                var world=body.terrain().column();
                var expected=new HashSet<List<Integer>>();
                for(int y=0;y<16;y++) for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                    int state=world.block(x,y,z);
                    if(facts.blockEntity(state))expected.add(List.of(pos.x()*16+x,y,pos.z()*16+z));
                }
                var actual=new HashSet<List<Integer>>();
                for(var marker:body.blockEntities()){
                    var m=marker.children();
                    assert new StringTag("DUMMY").equals(m.get("id"))&&new ByteTag((byte)1).equals(m.get("keepPacked"));
                    assert actual.add(List.of(((IntTag)m.get("x")).value(),((IntTag)m.get("y")).value(),((IntTag)m.get("z")).value()));
                }
                assert actual.equals(expected):pos;
                found+=actual.size();
            }
            // Light and write the actual cohort's FULL center, preserving marker rows.
            assert !columns.get(center).blockEntities().isEmpty() : "fixture center must persist pending sculk";
            var result=FreshStockLighting.finish(center,columns,true,SavedChunkTicks.stockOwner(),0);
            try(var file=AnvilRegionFile.open(folder,center.regionX(),center.regionZ(),true)){
                result.document().writeTo(file,AnvilCompression.DEFLATE,0);
            }
            try(var file=AnvilRegionFile.openReadOnly(folder,center.regionX(),center.regionZ())){
                var saved=ChunkNbtDocument.readFrom(file,center).orElseThrow();
                assert Arrays.equals(result.document().bytes(),saved.bytes());
                assert result.document().tag().children().get("block_entities").equals(
                        new ListTag(columns.get(center).blockEntities().isEmpty()?0:10,new ArrayList<Tag>(columns.get(center).blockEntities())));
            }
            assert found>0 : "fixture did not generate sculk markers";
            System.out.println("SculkPendingHandoffTest: stock deep-dark flat cohort retained "+found+" pending markers, "+columns.get(center).blockEntities().size()+" in the persisted FULL center");
        }finally{try(var files=Files.walk(folder)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
