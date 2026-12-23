package calcite.world;

import calcite.runtime.TicketedStockChunks;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class StockRetrogenBiomeOverlayTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final ChunkSectionNbt.Registry BIOMES=VanillaWorldRegistries.v26_4_1().biomes();
    private static final ChunkSectionNbt.Registry BLOCKS=VanillaWorldRegistries.v26_4_1().blockStates();
    private static int biome(String s){return BIOMES.decode(new StringTag("minecraft:"+s));}
    private static void equal(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static int old(int section,int x,int y,int z) {
        if(section<0)return biome("ocean");
        if(section==0&&y==0)return biome((x+z)%2==0?"desert":"forest");
        return biome((section+y)%2==0?"savanna":"deep_dark");
    }
    private static ChunkNbtDocument input(String status) {
        var doc=ChunkNbtDocument.createFull(CENTER,-4);
        for(int sec=-4;sec<20;sec++){
            var palette=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,BIOMES.size(),0);
            for(int x=0;x<4;x++)for(int y=0;y<4;y++)for(int z=0;z<4;z++)palette.set(x,y,z,old(sec,x,y,z));
            doc=doc.withSection(ChunkSectionNbt.create(sec)
                    .withPalette(RuntimePalette.Kind.BLOCK_STATES,BLOCKS,new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,BLOCKS.size(),0))
                    .withPalette(RuntimePalette.Kind.NOISE_BIOMES,BIOMES,palette));
        }
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("status",new StringTag("minecraft:"+status));
        fields.put("blending_data",new CompoundTag(Map.of("min_section",new IntTag(0),"max_section",new IntTag(16))));
        fields.put("retrogen",new CompoundTag(Map.of("has_below_zero_retrogen",new ByteTag((byte)1),
                "target_status",new StringTag("minecraft:full"),
                "statuses_to_rerun",new ListTag(8,List.of(new StringTag("minecraft:biomes"),
                        new StringTag("minecraft:terrain"),new StringTag("minecraft:features"))))));
        return doc.withTag(new CompoundTag(fields));
    }
    private static void settings(Path root,String source)throws Exception{
        var file=root.resolve("data/minecraft/world_gen_settings.dat");
        var image=WorldTimeFiles.Image.capture(file);
        var prior=(CompoundTag)((CompoundTag)WorldTimeFiles.document(image).tag()).children().get("data");
        var fields=new LinkedHashMap<>(prior.children());
        var dims=new LinkedHashMap<>(((CompoundTag)fields.get("dimensions")).children());
        dims.put(DIM,new CompoundTag(Map.of("type",new StringTag(DIM),"generator",new CompoundTag(Map.of(
                "type",new StringTag("minecraft:noise"),"settings",new StringTag(DIM),"biome_source",new CompoundTag(Map.of(
                "type",new StringTag("minecraft:fixed"),"biome",new StringTag("minecraft:"+source))))))));
        fields.put("dimensions",new CompoundTag(dims));
        fields.put("generate_structures",new ByteTag((byte)0));
        WorldTimeFiles.writeSavedData(image,new CompoundTag(fields),ignored->{});
    }
    public static void main(String[] args)throws Exception{
        var surfaces=SurfaceAssets.open(Path.of(System.getenv("CALCITE_TEST_SURFACE_ASSETS")));
        var carvers=CarverAssets.open(Path.of(System.getenv("CALCITE_TEST_CARVER_ASSETS")));
        var facts=Path.of(System.getenv("CALCITE_TEST_FEATURE_FACTS"));
        var root=Files.createTempDirectory("retrogen-biome-overlay");
        try {
            SavedWorldStartTest.setUp(root);
            var region=root.resolve("dimensions/minecraft/overworld/region");
            for(String source:List.of("sulfur_caves","ice_caves","plains","noise_biomes")){
                boolean savedDone=source.equals("noise_biomes");
                settings(root,savedDone?"ice_caves":source);
                var doc=input(savedDone?"noise_biomes":"empty");
                try(var disk=AnvilRegionFile.open(region,0,0,false)){doc.writeTo(disk,AnvilCompression.DEFLATE,71);}
                byte[] before;
                try(var disk=AnvilRegionFile.openReadOnly(region,0,0)){before=disk.read(CENTER).orElseThrow();}
                try(var save=SavedWorldStart.open(root)){
                    var generator=save.stockGeneration(DIM,surfaces,carvers,facts,null);
                    var storage=save.openStockChunkStorage(DIM,generator.settings(),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
                    var read=storage.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                    if(!(read instanceof TicketedStockChunks.SavedRead.Resume resumed)
                            ||!(resumed.cohort() instanceof FreshStockDecoration cohort))throw new AssertionError("not stock resume: "+read);
                    var quarts=cohort.quart(CENTER);
                    equal(quarts.size(),24);
                    for(int sec=-4;sec<20;sec++)for(int x=0;x<4;x++)for(int y=0;y<4;y++)for(int z=0;z<4;z++){
                        int expect=sec>=0||savedDone?old(sec,x,y,z):source.equals("plains")?old(0,x,0,z):biome(source);
                        int actual=quarts.get(sec+4).get(x,y,z);
                        if(actual!=expect)throw new AssertionError(source+" section "+sec+" "+x+","+y+","+z+": "+actual+" != "+expect);
                    }
                }
                try(var disk=AnvilRegionFile.openReadOnly(region,0,0)){equal(Arrays.equals(before,disk.read(CENTER).orElseThrow()),true);}
            }
        } finally {
            try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        System.out.println("four actual Anvil retrogen biome owners, 6144 quarts");
    }
}
