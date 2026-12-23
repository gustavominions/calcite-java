package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

public final class FeatureHeightUpdateTest {
    public static void main(String[] args) throws Exception {
        String features=System.getenv("CALCITE_TEST_FEATURE_FACTS"),surface=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),
                carvers=System.getenv("CALCITE_TEST_CARVER_ASSETS");
        if(features==null||surface==null||carvers==null)StandaloneSkip.missing("feature facts, surface assets and carver assets");
        var facts=FeatureFacts.open(Path.of(features));
        savedImposter(facts);
        carriedTicks(facts);
        carriedMarks(facts);
        var level=new NoiseTerrain.Level(-16,16);
        var base=new NoiseTerrain.Chunk(level,new int[4096],new int[256],new int[256],List.of(List.of()));
        var chunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(base)).toList();
        var region=new FeatureRegion(0,0,facts,chunks,0L,null,null,0,16);
        var center=chunks.get(4); var low=new FeatureRegion.Pos(2,-14,4);
        int stone=SurfaceAssets.state("minecraft:stone"),air=FeatureRegion.AIR;
        region.set(low,air,2);
        if(Arrays.stream(center.finalHeights).anyMatch(h->h!=null))throw new AssertionError("empty air write primed maps");
        region.direct(low.move(0,5,0),stone);
        region.set(low,stone,2);
        for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,
                WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES)) {
            if(region.height(kind,low.x(),low.z())!=-8)throw new AssertionError("first prime missed ore");
        }
        region.direct(low.move(0,9,0),stone);
        region.set(low,air,2);
        if(region.height(WorldChunk.Heightmap.WORLD_SURFACE,low.x(),low.z())!=-8)throw new AssertionError("low write rediscovered a higher ore");
        region.set(low.move(0,5,0),air,2);
        if(region.height(WorldChunk.Heightmap.WORLD_SURFACE,low.x(),low.z())!=-16)throw new AssertionError("clearing top must search below, not above");
        region.set(low.move(0,9,0),stone,2);
        if(region.height(WorldChunk.Heightmap.WORLD_SURFACE,low.x(),low.z())!=-4)throw new AssertionError("ordinary write did not raise height");

        var empty=Map.of("feature",Map.of("type","minecraft:simple_block","to_place",Map.of("id","minecraft:air")),"placement",List.of());
        var ore=Map.of("feature",Map.of("type","minecraft:ore","size",32L,"discard_chance_on_air_exposure",0.0,
                "targets",List.of(Map.of("state",Map.of("id","minecraft:stone"),"target",Map.of("predicate_type","minecraft:always_true")))),
                "placement",List.of());
        var seq=Map.of("feature",Map.of("type","minecraft:sequence","features",List.of(empty,ore)),"placement",List.of());
        var input=Map.of("seed","1837523","settings","minecraft:end","level",List.of(320L,16L),"shared",true,"final",true,
                "source",Map.of("type","minecraft:fixed","biome","minecraft:the_void"),"feature",seq,
                "ops",List.of(List.of("place",0L,0L,8L,322L,8L,"15"),List.of("place",0L,0L,8L,325L,8L,"1")));
        var frame=PlacedFeatureOracle.run(input,SurfaceAssets.open(Path.of(surface)),CarverAssets.open(Path.of(carvers)),facts);
        if(!frame.output().isEmpty()||frame.blobs().size()!=1)throw new AssertionError("missing ore transcript");
        byte[] body=frame.blobs().getFirst();
        String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        if(body.length!=56560||!digest.equals("4685f190d1f4174a9986b59ecd498336b43f2417f4765a65f9db0732df0c210e"))
            throw new AssertionError("shared ore transcript differs from faf2c24c: "+digest);
    }

    private static void carriedMarks(FeatureFacts facts){
        var dryShapes=java.util.Set.of(
                "BlockBehaviour","SlabBlock","ChainBlock","TrapDoorBlock","BaseRailBlock","EnderChestBlock",
                "BarrierBlock","CandleBlock","ConduitBlock","CopperGolemStatueBlock","DecoratedPotBlock",
                "DriedGhastBlock","HeavyCoreBlock","LightBlock","LightningRodBlock","SculkSensorBlock",
                "SculkShriekerBlock","ShelfBlock","SignBlock","WaterloggedTransparentBlock","MangroveRootsBlock");
        int dry=0;
        var walls=java.util.Set.copyOf(facts.resolve("block","#minecraft:walls"));
        String[] turns={"north","east","south","west"};
        int[] directions={2,5,3,4};
        for(int n=0;n<4;n++)for(String half:java.util.List.of("bottom","top")){
            int base=FeatureFacts.property(FeatureFacts.property(SurfaceAssets.state("oak_stairs"),"half",half),"facing",turns[n]);
            for(int side:java.util.List.of(-1,1))for(boolean outer:java.util.List.of(false,true)){
                int t=(n+side+4)%4;
                int other=FeatureFacts.property(FeatureFacts.property(SurfaceAssets.state("stone_stairs"),"half",half),"facing",turns[t]);
                int turnAt=outer?directions[n]:directions[n]^1;
                int cancel=outer?directions[t]^1:directions[t];
                String expected=(outer?"outer_":"inner_")+(side==-1?"left":"right");
                assert StockTemplateJoins.stairs(base,d->d==turnAt?other:0)==FeatureFacts.property(base,"shape",expected);
                assert StockTemplateJoins.stairs(base,d->d==turnAt?other:d==cancel?base:0)==FeatureFacts.property(base,"shape","straight");
                assert StockTemplateJoins.stairs(base,d->d==turnAt?other:d==cancel?-1:0)==-1;
            }
        }
        for(int s=0;s<ChunkProperties.vanilla26_4_1().stateCount();s++){
            boolean nativeDry=facts.fluid(s)==0&&dryShapes.contains(facts.shape(s));
            assert SavedPostProcessing.inert(s)==nativeDry : "post-process shape mismatch for "+s;
            if(nativeDry)dry++;
            String name=FeatureFacts.block(s);
            boolean dynamic=name.endsWith("shulker_box")||name.equals("minecraft:moving_piston")||name.equals("minecraft:bamboo")
                    ||name.equals("minecraft:pointed_dripstone")||name.equals("minecraft:sulfur_spike");
            int mask=SavedPostProcessing.supportMask(s);
            assert StockTemplateJoins.stair(s)==facts.shape(s).equals("StairBlock"):name;
            assert java.util.Set.of("minecraft:red_mushroom_block","minecraft:brown_mushroom_block","minecraft:mushroom_stem")
                    .contains(name)==facts.shape(s).equals("HugeMushroomBlock"):name;
            assert name.endsWith("_door")==facts.shape(s).equals("DoorBlock"):name;
            assert name.endsWith("_fence_gate")==facts.shape(s).equals("FenceGateBlock"):name;
            assert name.endsWith("_wall")==walls.contains(name):name;
            int attach=SavedPostProcessing.attachmentMask(s);
            if(dynamic){assert mask==-1&&attach==-1;continue;}
            for(int face=0;face<6;face++){
                assert ((mask & (1<<face))!=0)==facts.sturdy(s,face):name;
                assert ((attach & (1<<face))!=0)==(facts.sturdy(s,face)||facts.collisionFace(s,face)):name;
            }
            assert ((mask & 64)!=0)==facts.sturdyCenter(s,1):name;
        }
        var level=new NoiseTerrain.Level(0,16);
        var chunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(new NoiseTerrain.Chunk(level,
                new int[4096],new int[256],new int[256],List.of(List.of())))).toList();
        var region=new FeatureRegion(0,0,facts,chunks,42,null,null,0,16);
        var at=new FeatureRegion.Pos(3,6,5);
        var doc=ChunkNbtDocument.createFull(new ChunkPos(0,0),0);
        var reg=VanillaWorldRegistries.v26_4_1().biomes();
        var s=ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.NOISE_BIOMES,reg,
                new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,reg.size(),0));
        var f=new java.util.LinkedHashMap<>(doc.tag().children());
        var a=new ShortTag((short)0x563);var b=new ShortTag((short)0x132);
        f.put("PostProcessing",new ListTag(9,List.of(new ListTag(2,List.of(a,b,a)))));
        f.put("sections",new ListTag(10,List.of(s.tag())));doc=doc.withTag(new CompoundTag(f));
        var body=chunks.get(4);body.restoreSaved(doc,false);
        region.mark(at);region.mark(at.move(1,0,0));
        assert body.post.getFirst().equals(List.of(0x563,0x132,0x563,0x563,0x564));
        var west=chunks.get(3);west.restoreSaved(doc,true);
        assert west.post.getFirst().isEmpty();
        System.out.println("post-process: "+dry+" dry no-op states; all 37,840 states checked");
    }

    private static void carriedTicks(FeatureFacts facts){
        var level=new NoiseTerrain.Level(0,16);
        var chunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(new NoiseTerrain.Chunk(level,
                new int[4096],new int[256],new int[256],List.of(List.of())))).toList();
        var region=new FeatureRegion(0,0,facts,chunks,42,null,null,0,16);
        var stone=VanillaWorldRegistries.v26_4_1().blockTypeId("minecraft:stone");
        var at=new FeatureRegion.Pos(1,0,2);
        var saved=new calcite.game.ScheduledBlockTicks.Saved(stone,new calcite.game.BlockPos(1,0,2),37,-1);
        var body=chunks.get(4);
        body.blocksScheduled.restore(saved);body.blocksScheduled.restore(saved);
        assert region.hasBlockTick(stone,at);
        region.schedule(false,stone,at,3);region.schedule(false,stone,at.move(1,0,0),2);
        assert body.blocksScheduled.values().stream().map(FeatureRegion.Tick::priority).toList().equals(List.of(-1,-1,2));
    }

    // carry_on.calx::imposter_writes: regular feature writes count without changing the live neighbor.
    private static void savedImposter(FeatureFacts facts){
        var level=new NoiseTerrain.Level(0,16);
        var chunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(new NoiseTerrain.Chunk(level,
                new int[4096],new int[256],new int[256],List.of(List.of())))).toList();
        var body=chunks.get(4);
        var region=new FeatureRegion(0,0,facts,chunks,42,null,null,0,16);
        var at=new FeatureRegion.Pos(7,0,7);
        int stone=SurfaceAssets.state("minecraft:stone"),gold=SurfaceAssets.state("minecraft:gold_block");
        region.set(at,stone,3);
        body.imposter=true;
        assert region.set(at,gold,3)&&region.state(at)==stone;
        region.addEntity(at,new calcite.wire.NbtCodec.CompoundTag(Map.of()));
        region.mark(at);region.schedule(false,stone,at,0);
        assert !region.hasBlockTick(stone,at)&&body.entities.isEmpty()&&body.post.getFirst().isEmpty();
        // Direct section writes require an owner-side mutation log; do not pretend they're read-only.
        try{region.direct(at,gold);throw new AssertionError("unsupported imposter mutation was dropped");}
        catch(UnsupportedOperationException e){assert e.getMessage().contains("imposter");}
        assert region.section(at)==stone;
    }
}
