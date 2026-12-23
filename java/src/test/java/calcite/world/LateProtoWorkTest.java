package calcite.world;

import calcite.game.BlockPos;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

public final class LateProtoWorkTest {
    public static void main(String[] args)throws Exception {
        String path=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(path==null)StandaloneSkip.missing("stock feature facts");
        var facts=FeatureFacts.open(Path.of(path));
        var pos=new ChunkPos(0,0);
        var level=new NoiseTerrain.Level(0,16);
        var registry=VanillaWorldRegistries.v26_4_1();
        int stone=SurfaceAssets.state("minecraft:stone"),water=SurfaceAssets.state("minecraft:water");
        var blockStates=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.blockStates().size(),water);
        var section=ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.BLOCK_STATES,registry.blockStates(),blockStates)
                .withPalette(RuntimePalette.Kind.NOISE_BIOMES,registry.biomes(),new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,registry.biomes().size(),0));
        var before=ChunkNbtDocument.createFull(pos,0).withSection(section);
        var fields=new LinkedHashMap<>(before.tag().children());
        fields.put("status",new StringTag("minecraft:features"));
        fields.putAll(SavedChunkTicks.WORLDGEN.pack(89,new SavedChunkTicks.Queues(List.of(
                new Saved(registry.blockType(stone),new BlockPos(1,2,1),0,-1)),List.of())).children());
        fields.put("PostProcessing",new ListTag(9,List.of(new ListTag(2,List.of(new ShortTag((short)0x121))))));
        before=before.withTag(new CompoundTag(fields));
        var chunks=new ArrayList<FeatureRegion.Chunk>();
        for(int i=0;i<9;i++)chunks.add(new FeatureRegion.Chunk(SavedTerrainColumns.terrain(before,level)));
        var center=chunks.get(4);
        center.restoreSaved(before,false);
        check(LateProtoDecoration.merge(before,center).isEmpty(),"unchanged proto must not write");
        var region=new FeatureRegion(0,0,facts,chunks,42,null,null,0,16);
        region.schedule(false,registry.blockType(stone),new FeatureRegion.Pos(1,2,1),2);
        region.schedule(false,registry.blockType(stone),new FeatureRegion.Pos(2,3,2),1);
        region.schedule(true,1,new FeatureRegion.Pos(3,4,3),0);
        region.mark(new FeatureRegion.Pos(4,5,4));
        var delta=LateProtoDecoration.merge(before,center).orElseThrow();
        var after=delta.after();
        var queues=SavedChunkTicks.WORLDGEN.read(pos,after.tag());
        check(queues.blocks().equals(List.of(new Saved(registry.blockType(stone),new BlockPos(1,2,1),0,-1),
                new Saved(registry.blockType(stone),new BlockPos(2,3,2),0,1)))
                &&queues.fluids().equals(List.of(new Saved(1,new BlockPos(3,4,3),0,0))),"tick order, priority and dedup");
        check(SavedPostProcessing.offsets(after,0,1).equals(List.of(List.of(0x121,0x454))),"mark ordering");
        check(after.sections().getFirst().tag().equals(before.sections().getFirst().tag())
                &&after.tag().children().get("LastUpdate").equals(new LongTag(89)),"tick-only changes must not rebuild terrain or time");
        check(LateProtoDecoration.retainsMetadata(before,after),"metadata preserved");
        System.out.println("late proto work: zero-write no-op, scheduled order/dedup, marks and unchanged palettes");
    }
    private static void check(boolean v,String message){if(!v)throw new AssertionError(message);}
}
