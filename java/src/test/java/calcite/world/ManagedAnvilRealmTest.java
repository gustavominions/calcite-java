package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.MinecraftProtocol;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

public final class ManagedAnvilRealmTest {
    private static final String OVER="minecraft:overworld";
    private static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
    private static CompoundTag descriptor(long seed) {
        return new CompoundTag(Map.of("seed",new LongTag(seed),"dimension_type",new StringTag(OVER),"generator",new StringTag("minecraft:normal")));
    }
    private static void compressed(Path path,CompoundTag tag)throws IOException {
        try(var out=new GZIPOutputStream(Files.newOutputStream(path))){out.write(NbtCodec.writeNamed(new Named("",tag)));}
    }
    private static Path realm(Path root,String leaf,long seed,boolean inherited)throws Exception {
        var dir=root.resolve("dimensions/seeds/"+leaf);
        for(String sub:List.of("region","entities","poi","data/minecraft"))Files.createDirectories(dir.resolve(sub));
        Files.createFile(dir.resolve("calcite-world-managed"));
        compressed(dir.resolve("calcite-world.dat"),descriptor(seed));
        if(!inherited){
            var clocks=new CompoundTag(Map.of(OVER,new CompoundTag(Map.of("total_ticks",new LongTag(6021),"paused",new ByteTag((byte)1)))));
            var weather=SavedWorldWeather.pack(new PreparedOverworldEnvironment.Weather(1,12,4,true,true,false));
            var settings=new CompoundTag(Map.of("clocks",clocks,"weather",weather,"difficulty",new IntTag(3),
                    "pvp",new ByteTag((byte)0),"spawning",new ByteTag((byte)0)));
            compressed(dir.resolve("data/minecraft/world_border.dat"),new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),
                    "data",new CompoundTag(Map.of("calcite:world_settings",settings)))));
        }
        return dir;
    }
    private interface Op {void run()throws Exception;}
    private static void refuse(Op op)throws Exception{try{op.run();}catch(IOException e){return;}throw new AssertionError("admitted unsupported input");}
    private static int[] states(NoiseTerrain.Chunk c){
        int[] out=new int[384*256];int n=0;
        for(int y=-64;y<320;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)out[n++]=c.state(x,y,z);
        return out;
    }
    public static void main(String[] args)throws Exception {
        var assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        var tmp=Files.createTempDirectory("managed-meta");var root=tmp.resolve("save");
        try {
            StockWorldInitializer.createFlat(root,assets,987654321);
            var surface=SurfaceAssets.open(assets.resolve("surface.json.gz"));var carvers=CarverAssets.open(assets.resolve("carvers.json.gz"));
            var facts=assets.resolve("features.gz");var five=realm(root,"w5",5,false);var twelve=realm(root,"w12",12,true);
            var doc=ChunkNbtDocument.createFull(new ChunkPos(0,0),-4);
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("retrogen",new CompoundTag(Map.of("has_below_zero_retrogen",new ByteTag((byte)1))));
            var source=doc.withTag(new CompoundTag(fields));int[][] results=new int[2][];
            byte[] m5=Files.readAllBytes(five.resolve("calcite-world.dat")),m12=Files.readAllBytes(twelve.resolve("calcite-world.dat"));
            for(int round=0;round<2;round++)try(var save=SavedWorldStart.open(root)){
                check(save.commandSeed()==987654321L,"root seed");
                var a=save.prepareManagedRealm("seeds","seeds:w5",descriptor(5),surface,carvers,facts,null);
                var b=save.prepareManagedRealm("seeds","seeds:w12",descriptor(12),surface,carvers,facts,null);
                check(a.generation().dimension().equals("seeds:w5")&&a.generation().seed()==5&&b.generation().seed()==12,"explicit seed owners");
                check(a.clock().orElseThrow().totalTicks()==6021&&!a.running()&&a.weather().orElseThrow().thundering()
                        &&!a.pvp()&&!a.spawning()&&a.difficulty().equals("hard"),"local cut");
                check(b.clock().isPresent()&&b.running()&&!b.weather().orElseThrow().raining()
                        &&b.pvp()&&b.spawning()&&a.globalRules().equals(b.globalRules()),"inherited cut");
                if(round==0){
                    refuse(()->save.prepareManagedRealm("wrong","seeds:w5",descriptor(5),surface,carvers,facts,null));
                    refuse(()->save.prepareManagedRealm("seeds","seeds:../w5",descriptor(5),surface,carvers,facts,null));
                    refuse(()->save.prepareManagedRealm("seeds","seeds:w5",descriptor(12),surface,carvers,facts,null));
                    Files.createDirectory(five.resolve("storage"));
                    refuse(()->save.prepareManagedRealm("seeds","seeds:w5",descriptor(5),surface,carvers,facts,null));
                    Files.delete(five.resolve("storage"));
                    Files.move(five.resolve("calcite-world-managed"),five.resolve("marker-away"));
                    refuse(()->save.prepareManagedRealm("seeds","seeds:w5",descriptor(5),surface,carvers,facts,null));
                    Files.move(five.resolve("marker-away"),five.resolve("calcite-world-managed"));
                }
                int i=0;
                for(var r:List.of(a,b)){
                    int[] cells=states(r.generation().retrogen(source,List.of()));
                    if(round==0)results[i]=cells;else check(Arrays.equals(results[i],cells),"cold terrain identity");
                    i++;
                }
                check(!Arrays.equals(results[0],results[1]),"seed affects generated terrain, not only reported metadata");
                check(Arrays.equals(m5,Files.readAllBytes(five.resolve("calcite-world.dat")))&&Arrays.equals(m12,Files.readAllBytes(twelve.resolve("calcite-world.dat"))),"metadata not rewritten");
                check(save.realms().stream().noneMatch(r->r.name().startsWith("seeds:")),"no world registration");
            }
            int diff=0;for(int i=0;i<results[0].length;i++)if(results[0][i]!=results[1][i])diff++;
            System.out.println("managed realm cold preparation: 2 explicit seeds, 2 opens, 5 refusals, "+diff+" differing terrain cells, 196608 cold-equal cells; no live admission");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
