package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.FloatTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.ShortTag;
import calcite.wire.NbtCodec.StringTag;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.List;
import java.util.stream.IntStream;

public final class FeatureRegionBoundaryTest {
    public static void main(String[] args) throws Exception {
        String feature=System.getenv("CALCITE_TEST_FEATURE_FACTS"),surface=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),
                carvers=System.getenv("CALCITE_TEST_CARVER_ASSETS");
        if(feature==null||surface==null||carvers==null)StandaloneSkip.missing("feature facts, surface assets and carver assets");
        var facts=FeatureFacts.open(Path.of(feature));
        var level=new NoiseTerrain.Level(-16,16);
        var base=new NoiseTerrain.Chunk(level,new int[4096],new int[256],new int[256],List.of(List.of()));
        var chunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(base)).toList();
        var region=new FeatureRegion(0,0,facts,chunks,0L,null,null,0,16);
        var samples=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(base)).toList();
        var templates=new FeatureRegion(0,0,facts,samples,0L,null,null,0,16);
        templateLootDraws(templates,samples.get(4));
        templateCookerSavedFields(templates,samples.get(4));
        var center=chunks.get(4);
        var below=new FeatureRegion.Pos(3,-17,7);
        var above=new FeatureRegion.Pos(1,0,5);
        int soul=SurfaceAssets.state("minecraft:soul_sand"),magma=SurfaceAssets.state("minecraft:magma_block");
        int bell=SurfaceAssets.state("minecraft:bell");
        if(!region.set(below,soul,2)||!region.set(below,magma,2)||!region.set(below,soul,18))
            throw new AssertionError("in-zone write refused");
        if(!center.post.getFirst().equals(List.of(3|(7<<8),3|(7<<8))))
            throw new AssertionError("each unflagged write should mark the floor: "+center.post);
        if(!region.set(above,bell,2)||!region.set(above,bell,2))throw new AssertionError("bell refused");
        if(!region.poiChanges().equals(List.of(new FeatureRegion.Poi(above,-1,facts.poi(bell)),
                new FeatureRegion.Poi(above,-1,facts.poi(bell))))||!center.savedPois().isEmpty())
            throw new AssertionError("notify for each void-to-bell write but retain no out-of-height POI");
        if(!center.blockEntities.keySet().equals(java.util.Set.of(above)))
            throw new AssertionError("missing or duplicate pending marker");
        if(region.state(below)!=FeatureRegion.VOID||region.state(above)!=FeatureRegion.VOID
                ||region.state(below.move(0,1,0))!=FeatureRegion.AIR
                ||java.util.Arrays.stream(center.finalHeights).anyMatch(h->h!=null))
            throw new AssertionError("outside writes must not touch block storage or prime heightmaps");
        if(region.set(new FeatureRegion.Pos(32,0,0),bell,2)||region.poiChanges().size()!=2)
            throw new AssertionError("outside the nine chunks, no side effects");

        var diode=new FeatureRegion.Pos(4,-8,4);var side=diode.move(1,0,0);
        int repeater=FeatureFacts.property(SurfaceAssets.state("minecraft:repeater"),"facing","north");
        int comparator=FeatureFacts.property(FeatureFacts.property(SurfaceAssets.state("minecraft:comparator"),"facing","east"),"powered","true");
        region.set(side,comparator,2);
        int locked=FeatureFacts.property(repeater,"locked","true");
        if(StockTemplateCircuits.update(region,diode,repeater,4,FeatureRegion.AIR,"RepeaterBlock")==locked)
            throw new AssertionError("pending comparator powered its neighbor");
        region.templateEntity(side,comparator,new CompoundTag(Map.of("OutputSignal",new IntTag(7))),WorldgenRandom.legacy(1));
        if(StockTemplateCircuits.update(region,diode,repeater,4,FeatureRegion.AIR,"RepeaterBlock")!=locked)
            throw new AssertionError("saved comparator output did not lock its neighbor");
        region.templateEntity(side,comparator,new CompoundTag(Map.of("OutputSignal",new ByteTag((byte)7))),WorldgenRandom.legacy(1));
        if(StockTemplateCircuits.update(region,diode,locked,4,FeatureRegion.AIR,"RepeaterBlock")==locked)
            throw new AssertionError("non-int comparator output held the lock");

        var seq=Map.of("feature",Map.of("type","minecraft:sequence","features",List.of(simple("magma_block"),
                simple("beehive"))),"placement",List.of());
        var input=Map.of("seed","1837523","settings","minecraft:end","level",List.of(320L,16L),
                "source",Map.of("type","minecraft:fixed","biome","minecraft:the_void"),"feature",seq,
                "ops",List.of(List.of("place",0L,0L,4L,319L,4L,"2"),List.of("place",0L,0L,4L,336L,4L,"2")));
        var frame=PlacedFeatureOracle.run(input,SurfaceAssets.open(Path.of(surface)),CarverAssets.open(Path.of(carvers)),facts);
        if(!frame.output().isEmpty()||frame.blobs().size()!=1)throw new AssertionError("missing feature transcript");
        // Complete authored transcript from pinned Calx faf2c24c: two nonshared operations, nine chunks each.
        String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(frame.blobs().getFirst()));
        if(!digest.equals("c43f0973ce7f6b86f5511fbca24522c58c07e64e7eb4dbee0a30781e4ae34e83"))
            throw new AssertionError("height-edge feature transcript differs: "+digest);
    }
    private static void templateLootDraws(FeatureRegion region,FeatureRegion.Chunk chunk) {
        var p=new FeatureRegion.Pos(6,-8,8);
        var random=WorldgenRandom.xoroshiro(743);var ref=WorldgenRandom.xoroshiro(743);
        int sand=SurfaceAssets.state("minecraft:suspicious_sand"),chest=SurfaceAssets.state("minecraft:chest");
        var data=new CompoundTag(Map.of("LootTable",new StringTag("minecraft:archaeology/desert_well"),
                "LootTableSeed",new LongTag(123)));
        region.set(p,sand,2);
        region.templateEntity(p,sand,data,random);
        var brush=FeatureRegion.blockEntityTags(chunk).getFirst().children();
        if(!new LongTag(123).equals(brush.get("LootTableSeed"))||random.nextLong()!=ref.nextLong())
            throw new AssertionError("brushable block must keep its processor seed without drawing");
        region.set(p,chest,2);
        region.templateEntity(p,chest,data,random);
        var loot=FeatureRegion.blockEntityTags(chunk).getFirst().children();
        if(!new LongTag(ref.nextLong()).equals(loot.get("LootTableSeed")))
            throw new AssertionError("randomizable container must replace its processor seed");
        region.templateEntity(p,chest,new CompoundTag(Map.of()),random);
        ref.nextLong();
        if(FeatureRegion.blockEntityTags(chunk).getFirst().children().containsKey("LootTableSeed")
                ||random.nextLong()!=ref.nextLong())throw new AssertionError("draw even when no loot table is saved");
        region.templateEntity(p,chest,null,random);
        if(random.nextLong()!=ref.nextLong())throw new AssertionError("no template entity data must not draw");
        region.set(p,FeatureRegion.AIR,2);
    }

    private static void templateCookerSavedFields(FeatureRegion region,FeatureRegion.Chunk chunk) {
        var p=new FeatureRegion.Pos(6,-8,8);
        var random=WorldgenRandom.xoroshiro(53);
        int stand=SurfaceAssets.state("minecraft:brewing_stand");
        var potion=new CompoundTag(Map.of("Slot",new ByteTag((byte)2),"id",new StringTag("minecraft:potion"),
                "count",new IntTag(1),"components",new CompoundTag(Map.of("minecraft:potion_contents",
                new CompoundTag(Map.of("potion",new StringTag("minecraft:strong_healing")))))));
        var items=new ListTag(10,List.of(potion));
        region.set(p,stand,2);
        region.templateEntity(p,stand,new CompoundTag(Map.of("Items",items,"BrewTime",new ShortTag((short)7),
                "Fuel",new ByteTag((byte)2))),random);
        var saved=FeatureRegion.blockEntityTags(chunk).getFirst().children();
        if(!items.equals(saved.get("Items"))||!new FloatTag(1).equals(saved.get("speed_multiplier"))
                ||!new IntTag(7).equals(saved.get("BrewTime"))||!new IntTag(2).equals(saved.get("Fuel"))
                ||!new IntTag(400).equals(saved.get("total_brew_time"))||!new IntTag(20).equals(saved.get("total_fuel")))
            throw new AssertionError("template brewing stand must save its loaded fields");
        region.set(p,FeatureRegion.AIR,2);
        int furnace=SurfaceAssets.state("minecraft:smoker");
        region.set(p,furnace,2);
        region.templateEntity(p,furnace,new CompoundTag(Map.of("cooking_total_time",new ShortTag((short)21))),random);
        saved=FeatureRegion.blockEntityTags(chunk).getFirst().children();
        if(!new IntTag(21).equals(saved.get("cooking_total_time"))||!new IntTag(0).equals(saved.get("lit_time_remaining"))
                ||!new ListTag(0,List.of()).equals(saved.get("Items"))||!new FloatTag(1).equals(saved.get("speed_multiplier"))
                ||!new CompoundTag(Map.of()).equals(saved.get("RecipesUsed"))
                ||random.nextLong()!=WorldgenRandom.xoroshiro(53).nextLong())
            throw new AssertionError("template furnace must save its loaded fields without drawing random");
        region.set(p,FeatureRegion.AIR,2);
    }

    private static Map<?,?> simple(String block) {
        return Map.of("feature",Map.of("type","minecraft:simple_block","to_place",Map.of("id","minecraft:"+block)),
                "placement",List.of());
    }
}
