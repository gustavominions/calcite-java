package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;

/** Compare the actual stock selector to the original full dependency owner, not a surrogate column. */
public final class UniformFlatGroundTest {
    private static final String OVER="minecraft:overworld";
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final long SEED=-873421L;
    private static FlatWorldSettings.Layer layer(int n,String name){return new FlatWorldSettings.Layer(n,"minecraft:"+name);}
    private static void check(boolean v,String msg){if(!v)throw new AssertionError(msg);}
    private static void same(byte[] a,byte[] b,String what){check(Arrays.equals(a,b),what);}
    private static CompoundTag saved(String dimension,List<FlatWorldSettings.Layer> layers,String biome,boolean features,boolean lakes){
        var rows=new ArrayList<Tag>();
        for(var l:layers)rows.add(new CompoundTag(Map.of("height",new IntTag(l.height()),"block",new StringTag(l.block()))));
        var settings=new CompoundTag(Map.of("layers",new ListTag(10,rows),"biome",new StringTag(biome),
                "features",new ByteTag((byte)(features?1:0)),"lakes",new ByteTag((byte)(lakes?1:0))));
        return new CompoundTag(Map.of("seed",new LongTag(SEED),"generate_structures",new ByteTag((byte)0),
                "dimensions",new CompoundTag(Map.of(dimension,new CompoundTag(Map.of("type",new StringTag(OVER),
                "generator",new CompoundTag(Map.of("type",new StringTag("minecraft:flat"),"settings",settings))))))));
    }

    private static int cases,totalOldTerrain,totalOldPasses,totalNbt,totalPackets;
    private static void compare(Path root,SurfaceAssets assets,Path facts,ChunkPos pos,String biome,List<FlatWorldSettings.Layer> layers)throws Exception{
        var flat=new FlatWorldSettings(layers,biome,null,false,false);
        var old=FreshFlatDecoration.withoutStructures(pos,SEED,LEVEL,flat,assets,facts);
        var source=StockWorldGeneration.open(saved(OVER,layers,biome,false,false),OVER,assets,null,facts,null);
        var fresh=source.begin(pos);
        check(fresh.take().isEmpty(),"premature take");
        int oldTerrain=0,oldPasses=0;
        for(;;){var pass=old.nextDecoration();if(!old.advance())break;if(pass==null)oldTerrain++;else oldPasses++;}
        var a=old.take().orElseThrow();
        int i=0;while(fresh.advance()){check(fresh.nextDecoration()==null,"unexpected feature claim");i++;}
        check(i==9,"one materialization per owned result");
        var b=fresh.take().orElseThrow();check(a.keySet().equals(b.keySet())&&b.size()==9,"nine positions");
        check(!fresh.advance()&&fresh.take().isEmpty(),"one shot");
        // Replay FlatWorld.layered_lit directly, with its initial biome and Y/X/Z loop.
        var reg=VanillaWorldRegistries.v26_4_1();
        int biomeId=reg.biomes().decode(new StringTag(biome));
        var nativeShape=new WorldChunk(-64,24,ChunkProperties.vanilla26_4_1(),biomeId);
        int y0=-64;
        for(var layer:layers){
            int state=reg.blockStates().decode(new StringTag(layer.block()));
            for(int j=0;j<layer.height()&&y0<320;j++,y0++)
                if(state!=0)for(int x=0;x<16;x++)for(int z=0;z<16;z++)nativeShape.setBlock(x,y0,z,state);
        }
        byte[] nativeSections=nativeShape.writePacketSections();
        for(var p:a.keySet()){
            var x=a.get(p);var y=b.get(p);
            check(x.ticks().equals(y.ticks())&&x.structures().equals(y.structures())&&x.entities().equals(y.entities())
                    &&x.blockEntities().equals(y.blockEntities())&&x.pois().equals(y.pois()),"metadata");
            check(x.terrain().postProcessing().equals(y.terrain().postProcessing()),"pending offsets");
            var xx=x.terrain().column();var yy=y.terrain().column();
            same(nativeSections,yy.writePacketSections(),"layered_lit section bytes "+layers);
            for(var h:WorldChunk.Heightmap.values())check(Arrays.equals(xx.heightWords(h),yy.heightWords(h)),"height words "+h);
            for(int sy=-4;sy<20;sy++){
                var genReg=GeneratedBlockRegistry.stock();
                for(boolean quarts:new boolean[]{false,true}){
                    var want=x.terrain().storageSection(sy,genReg,quarts);
                    var got=y.terrain().storageSection(sy,genReg,quarts);
                    same(NbtCodec.writeNamed(new Named("",want.tag())),NbtCodec.writeNamed(new Named("",got.tag())),"section palettes/packed words "+sy);
                }
            }
        }
        var aa=FreshStockLighting.finish(pos,a,true,SavedChunkTicks.stockOwner(),734);
        var bb=FreshStockLighting.finish(pos,b,true,SavedChunkTicks.stockOwner(),734);
        var pkt=aa.full().packet().encode();same(pkt,bb.full().packet().encode(),"full wire");
        var nbt=aa.document().bytes();same(nbt,bb.document().bytes(),"FULL NBT");
        try(var out=AnvilRegionFile.open(root,pos.regionX(),pos.regionZ(),true)){
            out.write(pos,bb.document().bytes(),AnvilCompression.DEFLATE,123456);
        }
        try(var in=AnvilRegionFile.openReadOnly(root,pos.regionX(),pos.regionZ())){
            same(nbt,in.read(pos).orElseThrow(),"cold Anvil");
        }
        var at=b.get(pos).terrain().column();var neighbor=b.get(new ChunkPos(pos.x()+1,pos.z())).terrain().column();
        int before=at.block(0,-64,0),other=neighbor.block(0,-64,0);
        at.setBlock(0,-64,0,before==0?1:0);
        check(neighbor.block(0,-64,0)==other,"neighbor alias");
        var again=source.begin(pos);while(again.advance()){}
        check(again.take().orElseThrow().get(pos).terrain().column().block(0,-64,0)==before,"template alias");
        cases++;totalOldTerrain+=oldTerrain;totalOldPasses+=oldPasses;totalPackets+=pkt.length;totalNbt+=nbt.length;
    }

    public static void main(String[] args)throws Exception{
        String sf=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),ff=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(sf==null||ff==null){System.out.println("needs pinned surface and feature exports");System.exit(77);}
        var surface=SurfaceAssets.open(Path.of(sf));var facts=Path.of(ff);
        var root=Files.createTempDirectory("uniform-flat-ground");
        try{
            compare(root,surface,facts,new ChunkPos(-4,7),"minecraft:plains",List.of(layer(1,"bedrock"),layer(2,"dirt"),layer(1,"grass_block")));
            compare(root,surface,facts,new ChunkPos(8,-9),"minecraft:the_void",List.of(layer(6,"air")));
            compare(root,surface,facts,new ChunkPos(-33,-32),"minecraft:desert",List.of(layer(2,"stone"),layer(5,"air"),layer(1,"glowstone")));
            compare(root,surface,facts,new ChunkPos(31,32),"minecraft:forest",List.of(layer(381,"air"),layer(35,"stone")));
            var p=new ChunkPos(0,0);var stone=List.of(layer(1,"stone"));
            for(var block:List.of("torch","chest","composter"))
                check(StockWorldGeneration.open(saved(OVER,List.of(layer(1,block)),"minecraft:plains",false,false),OVER,surface,null,facts,null)
                        .begin(p) instanceof FreshFlatDecoration,block+" stays with full owner");
            for(var flags:List.of(new boolean[]{true,false},new boolean[]{false,true}))
                check(StockWorldGeneration.open(saved(OVER,stone,"minecraft:plains",flags[0],flags[1]),OVER,surface,null,facts,null)
                        .begin(p) instanceof FreshFlatDecoration,"decoration/structure owner");
            check(StockWorldGeneration.open(saved(OVER,List.of(layer(420,"stone")),"minecraft:plains",false,false),OVER,surface,null,facts,null)
                    .begin(p) instanceof FreshFlatDecoration,"uniform non-air full sections have distinct native wire palette");
            String other="minecraft:the_end";
            check(StockWorldGeneration.open(saved(other,stone,"minecraft:plains",false,false),other,surface,null,facts,null)
                    .begin(p) instanceof FreshFlatDecoration,"non-overworld");
            var base=StockWorldGeneration.open(saved(OVER,stone,"minecraft:plains",false,false),OVER,surface,null,facts,null);
            try{base.begin(new ChunkPos(30_000_000>>4,0));throw new AssertionError("boundary");}catch(IllegalArgumentException expected){}
            System.out.printf("uniform ground: %d physical FULL/cold cases, %d legacy terrain + %d decoration passes -> %d owned columns; %d packet and %d NBT bytes exact%n",
                    cases,totalOldTerrain,totalOldPasses,cases*9,totalPackets,totalNbt);
        }finally{try(var all=Files.walk(root)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
