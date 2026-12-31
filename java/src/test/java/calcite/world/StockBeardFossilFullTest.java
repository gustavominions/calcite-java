package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Real native scheduler FULL for an actual structure-positive stock fossil;
 * Java's existing fresh production cohort and physical Anvil save. */
public final class StockBeardFossilFullTest {
    private static final ChunkPos AT=new ChunkPos(-12,0);
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,256);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    private static boolean fossil(ChunkNbtDocument doc){
        var s=(CompoundTag)doc.tag().children().get("structures");
        var starts=(CompoundTag)s.children().get("starts");var refs=(CompoundTag)s.children().get("References");
        return starts.children().containsKey("minecraft:nether_fossil")||refs.children().containsKey("minecraft:nether_fossil");
    }
    private static int diff(int[] a,int[] b){
        check(a.length==b.length,"same whole body extent");int n=0;for(int i=0;i<a.length;i++)if(a[i]!=b[i])n++;return n;
    }
    private static int biomeDiff(ChunkNbtDocument a,ChunkNbtDocument b){
        int n=0;for(int sy=0;sy<16;sy++){
            var x=a.section(sy).orElseThrow().palette(RuntimePalette.Kind.BIOMES,R.biomes()).orElseThrow();
            var y=b.section(sy).orElseThrow().palette(RuntimePalette.Kind.BIOMES,R.biomes()).orElseThrow();
            for(int i=0;i<4096;i++)if(x.get(i)!=y.get(i))n++;
        }
        return n;
    }
    private static void compare(byte[] disk)throws Exception{
        byte[] raw;
        try(var in=new GZIPInputStream(Objects.requireNonNull(StockBeardFossilFullTest.class.getResourceAsStream("stock-beard-fossil-full-native.nbt.gz")))){raw=in.readAllBytes();}
        check(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw)).equals("b7cf976429f5fe73721db0318fb2a653049289cdc190dd73c3928b870eaebdf5"),"actual native generator FULL");
        var nativeDoc=ChunkNbtDocument.read(raw);check(nativeDoc.position().equals(AT)&&fossil(nativeDoc),"actual native fossil start or reference");
        var cold=ChunkNbtDocument.read(disk);check(cold.position().equals(AT)&&fossil(cold)&&cold.status().orElseThrow().equals("minecraft:full"),"cold actual fossil FULL");
        int blocks=diff(SavedTerrainColumns.blocks(nativeDoc,LEVEL),SavedTerrainColumns.blocks(cold,LEVEL));
        int biomes=biomeDiff(nativeDoc,cold);
        boolean structures=GeneratorChunkDifference.same(nativeDoc.tag().children().get("structures"),cold.tag().children().get("structures"));
        var nMaps=(CompoundTag)nativeDoc.tag().children().get("Heightmaps");var jMaps=(CompoundTag)cold.tag().children().get("Heightmaps");
        int maps=0;for(var k:List.of("WORLD_SURFACE","OCEAN_FLOOR","MOTION_BLOCKING","MOTION_BLOCKING_NO_LEAVES"))
            if(!GeneratorChunkDifference.same(nMaps.children().get(k),jMaps.children().get(k)))maps++;
        System.out.printf("actual fossil FULL native %d bytes Java %d bytes; %d/%d block, %d/%d biome, %d live heightmap differences, same structure metadata=%s, distinct light stages%n",
                raw.length,disk.length,blocks,LEVEL.height()*256,biomes,LEVEL.height()*256,maps,structures);
        check(blocks==0&&biomes==0&&maps==0&&structures,"native actual fossil FULL data mismatch");
    }
    public static void main(String[] args)throws Exception{
        // Split mode permits an independent native build and Java physical
        // generation to finish in either order; the default checks both.
        if(args.length==2&&args[0].equals("--compare")){compare(Files.readAllBytes(Path.of(args[1])));return;}
        boolean emit=args.length==2&&args[0].equals("--emit");
        String env=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(env==null)calcite.test.StandaloneSkip.missing("pinned stock play assets");
        var dir=Path.of(env);var jar=dir.resolve("server-26.4.1.jar");
        var surfaces=SurfaceAssets.open(dir.resolve("surface.json.gz"));var carv=CarverAssets.open(dir.resolve("carvers.json.gz"));
        var assets=StructureAssets.open(dir.resolve("structures.json.gz"),jar);var pools=JigsawPools.openStock(jar);
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:nether"));
        var owner=FreshWorldTerrain.withStructures("minecraft:nether",42,LEVEL,source,surfaces,carv,assets,pools);
        check(owner.structureProof(AT).adapted(),"controlled actual fresh fossil influence");
        var scalar=owner.generate(AT);var bulk=owner.generateBulkBeardReference(AT);
        check(Arrays.equals(scalar.terrain().copyBlocks(),bulk.terrain().copyBlocks())&&scalar.structures().equals(bulk.structures()),
                "explicit bulk reference exact actual surface/carver and metadata");
        for(int s=0;s<16;s++){
            check(scalar.terrain().fluidUpdates(s).equals(bulk.terrain().fluidUpdates(s))&&
                    scalar.noiseBiomes().get(s).sameExact(bulk.noiseBiomes().get(s)),"reference fluid marks/quarts");
        }
        for(int z=0;z<16;z++)for(int x=0;x<16;x++)
            check(scalar.terrain().oceanFloor(x,z)==bulk.terrain().oceanFloor(x,z)&&
                    scalar.terrain().worldSurface(x,z)==bulk.terrain().worldSurface(x,z),"reference WG heights");
        System.out.println("explicit fresh bulk fossil reference and default scalar surface/carver: 65,536 exact states, marks, quart palettes, WG heights and metadata");
        var generation=StockWorldGeneration.open(StockWorldInitializer.settings(42,false,false),"minecraft:the_nether",surfaces,carv,
                dir.resolve("features.gz"),new StockWorldGeneration.Structures(assets,pools,StockStructureTemplates.open(jar)));
        var cohort=generation.begin(AT);while(cohort.advance()){}
        var full=FreshStockLighting.finishStorage(AT,cohort.take().orElseThrow(),generation.sky(),SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock());
        var doc=full.document();check(doc.position().equals(AT)&&fossil(doc),"actual fresh Java fossil");
        var folder=Files.createTempDirectory("stock-beard-fossil-full");
        try{
            byte[] own=doc.bytes();
            try(var f=AnvilRegionFile.open(folder,AT.regionX(),AT.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
            try(var f=AnvilRegionFile.openReadOnly(folder,AT.regionX(),AT.regionZ())){
                byte[] disk=f.read(AT).orElseThrow();check(Arrays.equals(own,disk),"physical Java FULL raw cold");
                check(ChunkNbtDocument.read(disk).status().orElseThrow().equals("minecraft:full"),"cold FULL");
                if(emit){Files.write(Path.of(args[1]),disk);System.out.printf("physical Java FULL cold exact, %d bytes; native comparison pending%n",disk.length);}
                else compare(disk);
            }
        }finally{try(var paths=Files.walk(folder)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
