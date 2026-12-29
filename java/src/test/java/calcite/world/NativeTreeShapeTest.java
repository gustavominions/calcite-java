package calcite.world;

import java.util.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.io.*;
import java.security.MessageDigest;
import calcite.wire.NbtCodec.StringTag;

public final class NativeTreeShapeTest {
    private static final String BIOME="minecraft:old_growth_pine_taiga";
    private static void check(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}
    private static void nativeFaces()throws Exception{
        int[] count={0};
        try(var in=new BufferedReader(new InputStreamReader(new java.util.zip.GZIPInputStream(Objects.requireNonNull(
                NativeTreeShapeTest.class.getResourceAsStream("/calcite/world/native-tree-shape-calx.tsv.gz"))),StandardCharsets.US_ASCII))){
            for(int mode=0;mode<64;mode++){
                int xs=1+mode*7%13,ys=1+mode*11%21,zs=1+mode*13%17,minX=-33+mode%5,minY=-64+mode%7,minZ=31-mode%9;
                var shape=new TreeVoxelShape(minX,minY,minZ,xs,ys,zs);
                for(int x=0;x<xs;x++)for(int y=0;y<ys;y++)for(int z=0;z<zs;z++)
                    if(mode%7==0||(x*17+y*13+z*7+mode)%9<3)shape.fill(minX+x,minY+y,minZ+z);
                check(("shape|"+mode).equals(in.readLine()),"native shape header");
                shape.faces((p,d)->{
                    try{
                        String actual=p.x()+","+p.y()+","+p.z()+","+d;
                        check(actual.equals(in.readLine()),"native directed face "+actual);count[0]++;
                    }catch(IOException failure){throw new UncheckedIOException(failure);}
                });
            }
            check(in.readLine()==null,"native face stream tail");
        }
        var tooWide=TreeVoxelShape.bounded(List.of(List.of(new FeatureRegion.Pos(-4096,-64,-4096),
                new FeatureRegion.Pos(4096,300,4096))));
        check(tooWide==null,"oversized shape did not retain sparse lane");
        System.out.println("native tree Shape: "+count[0]+" direct ordered faces across 64 filled/sparse shapes, negative coordinates, oversized sparse fallback");
    }
    private static void physical()throws Exception{
        String supplied=System.getenv("CALCITE_TEST_FEATURE_FACTS"),surfacePath=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if(supplied==null||surfacePath==null)return;
        var surface=SurfaceAssets.open(Path.of(surfacePath));var facts=FeatureFacts.open(Path.of(supplied));
        var level=new NoiseTerrain.Level(-64,384);var at=new ChunkPos(0,0);
        var settings=new FlatWorldSettings(List.of(new FlatWorldSettings.Layer(1,"minecraft:bedrock"),
                new FlatWorldSettings.Layer(63,"minecraft:dirt"),new FlatWorldSettings.Layer(1,"minecraft:grass_block")),BIOME,List.of(),true,false);
        var local=new LinkedHashMap<ChunkPos,FeatureRegion.Chunk>();
        for(var p:FeatureDependencyPlan.window(at,1))local.put(p,new FeatureRegion.Chunk(settings.terrain(level,true)));
        var region=FeatureRegion.withRetainedBiomes(0,0,facts,List.copyOf(local.values()),42L,(x,y,z)->BIOME,surface,-63,384);
        var tree=new PlacedBlockFeature(Map.of("feature","minecraft:mega_pine","placement",List.of()),facts,new CarverProviders.Bounds(0,384,-63));
        check(tree.place(region,WorldgenRandom.xoroshiro(42),new FeatureRegion.Pos(8,1,8)),"stock mega pine refused");
        var biomes=VanillaWorldRegistries.v26_4_1().biomes();
        var quart=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,biomes.size(),biomes.decode(new StringTag(BIOME)));
        var quartSections=Collections.nCopies(24,quart);
        var columns=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
        for(var entry:local.entrySet()){
            var neighbors=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();
            for(var p:FeatureDependencyPlan.window(entry.getKey(),1))neighbors.put(p,quartSections);
            check(FeatureRegion.blockEntityTags(entry.getValue()).isEmpty(),"unexpected stock tree block entity");
            var prepared=FeatureRegion.handoffPrepared(entry.getKey(),entry.getValue(),42L,neighbors);
            columns.put(entry.getKey(),new FreshStockDecoration.Column(prepared.terrain(),prepared.ticks()));
        }
        var built=FreshStockLighting.finish(at,columns,true,SavedChunkTicks.stockOwner(),0);
        var folder=Files.createTempDirectory("native-tree-shape");
        try{
            try(var file=AnvilRegionFile.open(folder,0,0,true)){built.document().writeTo(file,AnvilCompression.DEFLATE,71);}
            try(var file=AnvilRegionFile.openReadOnly(folder,0,0)){
                var cold=ChunkNbtDocument.read(file.read(at).orElseThrow());
                check(Arrays.equals(cold.bytes(),built.document().bytes()),"cold full tree terrain");
                var physical=SavedTerrainColumns.blocks(cold,level);
                check(Arrays.equals(physical,local.get(at).blocks),"cold full tree state values");
            }
        }finally{try(var paths=Files.walk(folder)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
        var hash=MessageDigest.getInstance("SHA-256");
        for(var entry:local.entrySet())for(int state:entry.getValue().blocks){
            hash.update((byte)(state>>8));hash.update((byte)state);
        }
        System.out.println("actual stock mega pine + FULL lighting: 9×98304 states SHA "+HexFormat.of().formatHex(hash.digest())+
                "; exact physical cold FULL center, no ticket or live owner");
    }
    public static void main(String[] args)throws Exception{
        if(args.length>0&&args[0].equals("physical")){physical();return;}
        nativeFaces();physical();
    }
}
