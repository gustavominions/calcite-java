package calcite.world;

import calcite.config.OrderedProperties;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** The configured stock origin owner is the actual Worker's selected
 * noise settings, not a generic normal-climate target. Real first
 * startup is tested with already-saved FULL safe terrain at both
 * native target and the old erroneous normal origin. */
public final class ConfiguredInitialOriginTest {
    private static final String OVER="minecraft:overworld",NETHER="minecraft:the_nether",END="minecraft:the_end";
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private record Native(String preset,long seed,ChunkPos origin){}
    private static List<Native> witness()throws IOException{
        var rows=new ArrayList<Native>();
        try(var in=Objects.requireNonNull(ConfiguredInitialOriginTest.class.getResourceAsStream("native-configured-initial-origin.tsv"));
            var reader=new BufferedReader(new InputStreamReader(in,StandardCharsets.UTF_8))){
            for(String line;(line=reader.readLine())!=null;){var a=line.split("\t");
                rows.add(new Native(a[0],Long.parseLong(a[1]),new ChunkPos(Integer.parseInt(a[2]),Integer.parseInt(a[3]))));}
        }
        return List.copyOf(rows);
    }
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static OrderedProperties props(String preset,long seed){
        String raw="level-type=minecraft:"+preset+"\nlevel-seed="+seed+"\ngenerate-structures=false\n";
        return OrderedProperties.decode(raw.getBytes(StandardCharsets.UTF_8)).properties();
    }
    private static ChunkNbtDocument safeColumn(ChunkPos at,int floor){
        var registry=R.blockStates();int stone=registry.decode(new StringTag("minecraft:stone"));
        var air=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);
        var plains=new RuntimePalette(RuntimePalette.Kind.BIOMES,R.biomes().size(),R.biomes().decode(new StringTag("minecraft:plains")));
        var terrain=new WorldChunk(-64,24,ChunkProperties.vanilla26_4_1());
        var ground=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);
        for(int z=0;z<16;z++)for(int x=0;x<16;x++){ground.set(x,floor&15,z,stone);terrain.setBlock(x,floor,z,stone);}
        var sections=new ArrayList<Tag>();
        for(int y=-5;y<=20;y++){
            var sky=new NibbleLayer(y>(floor>>4)?15:0);
            if(y==(floor>>4))for(int z=0;z<16;z++)for(int x=0;x<16;x++)for(int yy=(floor&15)+1;yy<16;yy++)sky.set(x,yy,z,15);
            var row=ChunkSectionNbt.create(y).withLight(true,sky).withLight(false,new NibbleLayer(0));
            if(y>=-4&&y<20)row=row.withPalette(RuntimePalette.Kind.BLOCK_STATES,registry,y==(floor>>4)?ground:air)
                    .withPalette(RuntimePalette.Kind.BIOMES,R.biomes(),plains);
            sections.add(row.tag());
        }
        var fields=new LinkedHashMap<>(ChunkNbtDocument.createFull(at,-4).tag().children());
        var heights=new LinkedHashMap<String,Tag>();
        for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))
            heights.put(kind.name(),new LongArrayTag(terrain.heightWords(kind)));
        fields.put("sections",new ListTag(10,sections));fields.put("Heightmaps",new CompoundTag(heights));fields.put("isLightOn",new ByteTag((byte)1));
        return ChunkNbtDocument.createFull(at,-4).withTag(new CompoundTag(fields));
    }
    private static void write(Path folder,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();try(var file=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,77);}
    }
    private static Map<Path,byte[]> regionBytes(Path root)throws IOException{
        var result=new LinkedHashMap<Path,byte[]>();
        try(var walk=Files.walk(root)){for(var f:walk.filter(p->p.toString().endsWith(".mca")).sorted().toList())result.put(root.relativize(f),Files.readAllBytes(f));}
        return result;
    }
    private static void compareRegionBytes(Map<Path,byte[]> before,Map<Path,byte[]> after){
        eq(before.keySet(),after.keySet());before.forEach((path,bytes)->check(Arrays.equals(bytes,after.get(path)),"changed physical terrain "+path));
    }
    private static void firstWorld(Path root,Path assets,VerifiedVanillaBundle bundle,SurfaceAssets surfaces,CarverAssets carvers,Native nativeRow,Native wrong)throws Exception{
        check(!nativeRow.origin.equals(wrong.origin),"native counterexample required");
        StockWorldInitializer.createFromProperties(root,assets,props("large_biomes",nativeRow.seed),false,bundle);
        check(!LevelDatFile.readCurrent(root).initialized(),"first native settings owner initialized early");
        byte[] settingsBefore=Files.readAllBytes(root.resolve("data/minecraft/world_gen_settings.dat"));
        var folder=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
        var nativeGround=safeColumn(nativeRow.origin,70);var oldGround=safeColumn(wrong.origin,80);
        write(folder,nativeGround);write(folder,oldGround);
        var before=regionBytes(root);
        var want=new BlockPos(nativeRow.origin.x()<<4,71,nativeRow.origin.z()<<4);
        try(var owner=SavedWorldStart.openForStockStartup(root,null,null,0)){
            boolean refused=false;
            try{owner.stockGeneration(OVER,surfaces,carvers,assets.resolve("features.gz"),null);}
            catch(IOException expected){refused=true;}
            check(refused,"uninitialized general generation gate changed");
            owner.initializeStockSpawn(surfaces,carvers,assets.resolve("features.gz"),null,SavedChunkTicks.stockOwner());
            eq(want,owner.metadata().spawn().pos());check(owner.metadata().initialized(),"native first-world stage not finished");
            owner.initializeStockSpawn(surfaces,carvers,assets.resolve("features.gz"),null,SavedChunkTicks.stockOwner());
            eq(want,owner.metadata().spawn().pos());
        }
        var level=LevelDatFile.readCurrent(root);eq(want,level.spawn().pos());check(level.initialized(),"physical level not initialized");
        check(Arrays.equals(settingsBefore,Files.readAllBytes(root.resolve("data/minecraft/world_gen_settings.dat"))),"configured settings overwritten");
        compareRegionBytes(before,regionBytes(root));
        try(var owner=SavedWorldStart.open(root)){eq(want,owner.metadata().spawn().pos());}
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(path==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(path);var rows=witness();var surfaces=SurfaceAssets.open(assets.resolve("surface.json.gz"));
        var carvers=CarverAssets.open(assets.resolve("carvers.json.gz"));var facts=assets.resolve("features.gz");
        for(var row:rows){
            boolean realm=row.preset.equals("nether")||row.preset.equals("end");
            var settings=StockWorldInitializer.presetSettings(row.seed,"minecraft:"+(realm?"normal":row.preset),false,false,null);
            var dimension=row.preset.equals("nether")?NETHER:row.preset.equals("end")?END:OVER;
            eq(row.origin,StockWorldGeneration.open(settings,dimension,surfaces,carvers,facts,null).initialOrigin());
        }
        var root=Files.createTempDirectory("native-configured-origin");
        try{
            var bundle=VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar"));
            for(long seed:new long[]{42,-43}){
                var configured=rows.stream().filter(r->r.preset.equals("large_biomes")&&r.seed==seed).findFirst().orElseThrow();
                var normal=rows.stream().filter(r->r.preset.equals("normal")&&r.seed==seed).findFirst().orElseThrow();
                firstWorld(root.resolve("large-"+seed),assets,bundle,surfaces,carvers,configured,normal);
            }
            System.out.println("configured native Worker.origin: "+rows.size()+" exact native preset/seed rows, two actual first-stock-startup metadata/cold MCA cuts choose configured origin, no terrain rewrites");
        }finally{try(var walk=Files.walk(root)){for(var f:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
