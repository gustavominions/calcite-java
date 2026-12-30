package calcite.world;

import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Actual uniform owner and old generation/lighting pipeline on signed, independent positions. */
public final class UniformFlatLightTest {
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final SavedChunkFeed.Dimension DIM=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final long SEED=42;
    private static void require(boolean v,String what){if(!v)throw new AssertionError(what);}
    private static FlatWorldSettings.Layer layer(int n,String id){return new FlatWorldSettings.Layer(n,"minecraft:"+id);}

    private static CompoundTag settings(List<FlatWorldSettings.Layer> layers){
        var rows=new ArrayList<Tag>();
        for(var l:layers)rows.add(new CompoundTag(Map.of("height",new IntTag(l.height()),"block",new StringTag(l.block()))));
        var flat=new CompoundTag(Map.of("layers",new ListTag(10,rows),"biome",new StringTag("minecraft:plains")));
        return new CompoundTag(Map.of("seed",new LongTag(SEED),"generate_structures",new ByteTag((byte)0),"dimensions",
                new CompoundTag(Map.of("minecraft:overworld",new CompoundTag(Map.of("type",new StringTag("minecraft:overworld"),
                        "generator",new CompoundTag(Map.of("type",new StringTag("minecraft:flat"),"settings",flat))))))));
    }

    private static Map<ChunkPos,FreshStockDecoration.Column> finish(StockWorldGeneration.Cohort cohort){
        while(cohort.advance()){}
        return cohort.take().orElseThrow();
    }
    private static StockWorldGeneration generator(SurfaceAssets surfaces,Path facts,List<FlatWorldSettings.Layer> layers)throws Exception{
        return StockWorldGeneration.open(settings(layers),"minecraft:overworld",surfaces,null,facts,null);
    }
    private static Map<ChunkPos,FreshStockDecoration.Column> old(ChunkPos p,SurfaceAssets surfaces,Path facts,
                            List<FlatWorldSettings.Layer> layers)throws Exception{
        return finish(FreshFlatDecoration.withoutStructures(p,SEED,LEVEL,
                new FlatWorldSettings(layers,"minecraft:plains",null,false,false),surfaces,facts));
    }
    private static void layers(List<NibbleLayer> a,List<NibbleLayer> b,String title){
        require(a.size()==b.size(),title+" span");
        for(int i=0;i<a.size();i++){
            var x=a.get(i);var y=b.get(i);
            require(x==null?y==null:y!=null&&x.isEmpty()==y.isEmpty()&&Arrays.equals(x.toBytes(),y.toBytes()),title+i);
        }
    }

    // Native FlatWorld.layered_lit starts its live palette with air, unlike
    // the ordinary generated-section packer used by old(). Rebuild the
    // exact live section order independently, as UniformFlatGroundTest does;
    // the old path still independently supplies the heights, lighting and
    // compact disk NBT. No wire comparison is dropped.
    private static WorldChunk layeredReference(List<FlatWorldSettings.Layer> blocks){
        var registry=VanillaWorldRegistries.v26_4_1();
        int biome=registry.biomes().decode(new StringTag("minecraft:plains"));
        var shape=new WorldChunk(LEVEL.minY(),LEVEL.height()>>4,ChunkProperties.vanilla26_4_1(),biome);
        var flat=new FlatWorldSettings(blocks,"minecraft:plains",null,false,false);
        int[] layers=flat.adjustedLayers();
        for(int row=0;row<Math.min(layers.length,LEVEL.height());row++)
            if(layers[row]!=0)for(int x=0;x<16;x++)for(int z=0;z<16;z++)
                shape.setBlock(x,LEVEL.minY()+row,z,layers[row]);
        return shape;
    }

    private static int totalWire,totalNbt,totalStorage,pristine,fallbacks;
    private static FreshStockLighting.Generated compare(ChunkPos p,Map<ChunkPos,FreshStockDecoration.Column> a,
                                  Map<ChunkPos,FreshStockDecoration.Column> b,boolean sky,WorldChunk layered)throws Exception{
        var expected=FreshStockLighting.finish(p,a,sky,TICKS,42);
        var actual=FreshStockLighting.finish(p,b,sky,TICKS,42);
        var reference=expected.full().packet();
        var wire=new ChunkPacket(p,reference.heightmaps(),layered.writePacketSections(),
                reference.blockEntities(),reference.light()).encode();
        var nbt=expected.document().bytes();
        require(Arrays.equals(wire,actual.full().packet().encode()),"wire "+p);
        require(Arrays.equals(nbt,actual.document().bytes()),"NBT "+p);
        var bound=new SavedChunkFeed.Dimension(-64,24,sky);
        var x=expected.full().lightingBody(bound);var y=actual.full().lightingBody(bound);
        layers(x.block(),y.block(),"live block");layers(x.sky(),y.sky(),"live sky");
        totalWire+=wire.length;totalNbt+=nbt.length;
        return actual;
    }

    private static void run(SurfaceAssets surfaces,Path facts,List<FlatWorldSettings.Layer> blocks,int serial)throws Exception{
        var a=new ChunkPos(-32-serial,31+serial);var b=new ChunkPos(64+serial,-65-serial);
        var stock=generator(surfaces,facts,blocks);
        // First settlement races across two actual requests; both must use one private immutable light.
        FreshStockLighting.Generated first,second;
        try(var jobs=Executors.newFixedThreadPool(2)){
            var f=jobs.submit(()->FreshStockLighting.finish(a,finish(stock.begin(a)),true,TICKS,42));
            var g=jobs.submit(()->FreshStockLighting.finish(b,finish(stock.begin(b)),true,TICKS,42));
            first=f.get();second=g.get();
        }
        var light=first.full().packet().light();
        require(light==second.full().packet().light(),"duplicate flat light settlement");
        pristine+=2;
        for(var p:List.of(a,b)){
            var output=compare(p,old(p,surfaces,facts,blocks),finish(stock.begin(p)),true,layeredReference(blocks));
            require(output.full().packet().light()==light,"no reuse for later pristine ground");pristine++;
        }
        var wantStorage=FreshStockLighting.finishStorage(a,old(a,surfaces,facts,blocks),true,TICKS,42,GeneratedBlockRegistry.stock());
        var gotStorage=FreshStockLighting.finishStorage(a,finish(stock.begin(a)),true,TICKS,42,GeneratedBlockRegistry.stock());
        var raw=wantStorage.document().bytes();require(Arrays.equals(raw,gotStorage.document().bytes()),"storage-only light");
        totalStorage+=raw.length;
        var temp=Files.createTempDirectory("uniform-flat-light");
        try{
            try(var region=AnvilRegionFile.open(temp,a.regionX(),a.regionZ(),true)){
                region.write(a,gotStorage.document().bytes(),AnvilCompression.DEFLATE,42);
            }
            try(var region=AnvilRegionFile.openReadOnly(temp,a.regionX(),a.regionZ())){
                require(Arrays.equals(raw,region.read(a).orElseThrow()),"cold Anvil");
            }
        }finally{try(var paths=Files.walk(temp)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
        // Editing only a neighboring column must invalidate the flat neighborhood receipt.
        var baseline=old(b,surfaces,facts,blocks);
        var edited=finish(stock.begin(b));
        var right=new ChunkPos(b.x()+1,b.z());
        int glow=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:glowstone"));
        baseline.get(right).terrain().column().setBlock(0,-40,0,glow);
        edited.get(right).terrain().column().setBlock(0,-40,0,glow);
        var changed=compare(b,baseline,edited,true,layeredReference(blocks));
        require(changed.full().packet().light()!=light,"modified neighbor reused cache");fallbacks++;
        // A center edit also exercises real light emission, even after the cache is seeded.
        baseline=old(b,surfaces,facts,blocks);edited=finish(stock.begin(b));
        baseline.get(b).terrain().column().setBlock(15,-40,15,glow);
        edited.get(b).terrain().column().setBlock(15,-40,15,glow);
        var centerShape=layeredReference(blocks);centerShape.setBlock(15,-40,15,glow);
        changed=compare(b,baseline,edited,true,centerShape);
        require(changed.full().packet().light()!=light&&!changed.full().packet().light().block().isEmpty(),"edited center reused light");fallbacks++;
        baseline=old(b,surfaces,facts,blocks);edited=finish(stock.begin(b));
        int desert=VanillaWorldRegistries.v26_4_1().biomes().decode(new StringTag("minecraft:desert"));
        baseline.get(b).terrain().column().setBiome(0,-64,0,desert);
        edited.get(b).terrain().column().setBiome(0,-64,0,desert);
        var biomeShape=layeredReference(blocks);biomeShape.setBiome(0,-64,0,desert);
        changed=compare(b,baseline,edited,true,biomeShape);
        require(changed.full().packet().light()!=light,"biome change reused receipt");fallbacks++;
        baseline=old(b,surfaces,facts,blocks);edited=finish(stock.begin(b));
        var map=new BitStorage(9,256);map.set(0,44);
        baseline.get(b).terrain().column().setHeightWords(WorldChunk.Heightmap.WORLD_SURFACE,map.words());
        edited.get(b).terrain().column().setHeightWords(WorldChunk.Heightmap.WORLD_SURFACE,map.words());
        changed=compare(b,baseline,edited,true,layeredReference(blocks));
        require(changed.full().packet().light()!=light,"height change reused receipt");fallbacks++;
        // A second uniform owner with identical blocks is still a different private receipt.
        var another=generator(surfaces,facts,blocks);
        var mixed=new HashMap<>(finish(stock.begin(b)));mixed.put(right,finish(another.begin(b)).get(right));
        changed=compare(b,old(b,surfaces,facts,blocks),mixed,true,layeredReference(blocks));
        require(changed.full().packet().light()!=light,"mixed owner reused cache");fallbacks++;
        changed=compare(b,old(b,surfaces,facts,blocks),finish(stock.begin(b)),false,layeredReference(blocks));
        require(changed.full().packet().light()!=light&&changed.full().packet().light().skyMask().length==0,"skyless fallback");fallbacks++;
        byte[] before=second.full().packet().encode();
        var skyMask=light.skyMask();if(skyMask.length!=0)skyMask[0]^=1;
        var arrays=light.sky();if(!arrays.isEmpty())arrays.getFirst()[0]^=1;
        var later=FreshStockLighting.finish(b,finish(stock.begin(b)),true,TICKS,42);
        require(later.full().packet().light()==light&&Arrays.equals(before,later.full().packet().encode()),
                "fallback or exposed mask mutated ordinary cached snapshot");pristine++;
    }

    public static void main(String[] args)throws Exception{
        String sf=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),ff=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(sf==null||ff==null){System.out.println("needs pinned surface and feature exports");System.exit(77);}
        var surfaces=SurfaceAssets.open(Path.of(sf));var facts=Path.of(ff);
        run(surfaces,facts,List.of(layer(1,"bedrock"),layer(2,"dirt"),layer(1,"grass_block")),0);
        run(surfaces,facts,List.of(layer(3,"air"),layer(1,"glowstone"),layer(1,"stone")),1);
        run(surfaces,facts,List.of(layer(8,"air")),2);
        System.out.printf("flat light: 3 private settlements for %d pristine FULL requests; %d guarded engine fallbacks; %d packet, %d FULL NBT, %d physical storage-only NBT bytes exact%n",
                pristine,fallbacks,totalWire,totalNbt,totalStorage);
    }
}
