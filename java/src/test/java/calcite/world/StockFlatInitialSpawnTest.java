package calcite.world;

import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;

public final class StockFlatInitialSpawnTest {
    private static final NoiseTerrain.Level LEVEL = new NoiseTerrain.Level(-64,384);
    private static FlatWorldSettings.Layer layer(int height,String block) {
        return new FlatWorldSettings.Layer(height,"minecraft:"+block);
    }
    private static FlatWorldSettings settings(List<FlatWorldSettings.Layer> layers,Object overrides,
                                               boolean features,boolean lakes) {
        return new FlatWorldSettings(layers,"minecraft:plains",overrides,features,lakes);
    }
    private static void equal(Object got,Object expected) {
        if(!Objects.equals(got,expected))throw new AssertionError(got+" != "+expected);
    }
    public static void main(String[] args)throws Exception {
        var classic=settings(List.of(layer(1,"bedrock"),layer(2,"dirt"),layer(1,"grass_block")),List.of(),false,false);
        equal(classic.varies(true),false);
        equal(StockWorldSpawn.uniformFlat(classic,LEVEL),new BlockPos(0,-60,0));
        equal(StockWorldSpawn.uniformFlat(settings(List.of(),null,false,false),LEVEL),new BlockPos(8,-64,8));
        equal(StockWorldSpawn.uniformFlat(settings(List.of(layer(7,"air")),null,false,false),LEVEL),new BlockPos(8,-57,8));
        equal(StockWorldSpawn.uniformFlat(settings(List.of(layer(3,"water")),null,false,false),LEVEL),new BlockPos(8,-61,8));
        equal(StockWorldSpawn.uniformFlat(settings(List.of(layer(500,"air")),null,false,false),LEVEL),new BlockPos(8,320,8));
        equal(settings(List.of(),null,false,false).varies(true),true);
        equal(settings(List.of(),List.of("minecraft:unknown"),false,false).varies(true),true);
        equal(settings(List.of(),List.of(),false,true).varies(false),true);
        equal(settings(List.of(layer(1,"torch")),List.of(),false,false).varies(false),true);
        equal(settings(List.of(layer(1,"cave_air")),List.of(),false,false).varies(false),true);
        equal(settings(List.of(layer(1,"air")),List.of(),true,false).varies(false),false);
        equal(new FlatWorldSettings(List.of(),"minecraft:the_void",List.of(),true,false).varies(false),true);
        var visited=new ArrayList<ChunkPos>();
        var empty=new WorldChunk(-64,24,ChunkProperties.vanilla26_4_1());
        equal(StockWorldSpawn.select(new ChunkPos(0,0),at->{visited.add(at);return empty;},-61),new BlockPos(8,-61,8));
        equal(visited.size(),121);
        equal(visited.subList(0,5),List.of(new ChunkPos(0,0),new ChunkPos(1,0),new ChunkPos(1,1),new ChunkPos(0,1),new ChunkPos(-1,1)));

        var root=Files.createTempDirectory("stock-flat-initial-spawn");
        try {
            SavedWorldStartTest.setUp(root);
            var level=LevelDatFile.readCurrent(root);
            LevelDatFile.saveCurrent(root,new LevelData(level.name(),level.gameType(),level.difficulty(),level.allowCommands(),
                    level.time(),level.spawn(),false,level.brands(),level.modded(),level.removedFeatures(),level.versionHistory(),
                    level.player(),level.packs(),level.features()),System.currentTimeMillis());
            var file=root.resolve("data/minecraft/world_gen_settings.dat");
            var image=WorldTimeFiles.Image.capture(file);
            var old=(CompoundTag)((CompoundTag)WorldTimeFiles.document(image).tag()).children().get("data");
            var fields=new LinkedHashMap<>(old.children());
            var dims=new LinkedHashMap<>(((CompoundTag)fields.get("dimensions")).children());
            var flat=new CompoundTag(Map.of("layers",new ListTag(10,List.of(new CompoundTag(
                    Map.of("height",new IntTag(3),"block",new StringTag("minecraft:water"))))),
                    "biome",new StringTag("minecraft:plains"),"features",new ByteTag((byte)0),"lakes",new ByteTag((byte)0)));
            dims.put("minecraft:overworld",new CompoundTag(Map.of("type",new StringTag("minecraft:overworld"),
                    "generator",new CompoundTag(Map.of("type",new StringTag("minecraft:flat"),"settings",flat)))));
            fields.put("dimensions",new CompoundTag(dims));
            fields.put("generate_structures",new ByteTag((byte)0));fields.put("bonus_chest",new ByteTag((byte)0));
            WorldTimeFiles.writeSavedData(image,new CompoundTag(fields),ignored->{});
            var before=regionImages(root);
            var surfaces=SurfaceAssets.open(Path.of(System.getenv("CALCITE_TEST_SURFACE_ASSETS")));
            var carvers=CarverAssets.open(Path.of(System.getenv("CALCITE_TEST_CARVER_ASSETS")));
            var facts=Path.of(System.getenv("CALCITE_TEST_FEATURE_FACTS"));
            try(var save=SavedWorldStart.openForStockStartup(root,null,null,0)){
                save.initializeStockSpawn(surfaces,carvers,facts,null,SavedChunkTicks.stockOwner());
                equal(save.metadata().initialized(),true);
                equal(save.metadata().spawn().pos(),new BlockPos(8,-61,8));
                save.initializeStockSpawn(surfaces,carvers,facts,null,SavedChunkTicks.stockOwner());
            }
            equal(LevelDatFile.readCurrent(root).spawn().pos(),new BlockPos(8,-61,8));
            equal(regionImages(root),before);
        } finally {
            try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }

    private static Map<Path,String> regionImages(Path root)throws Exception {
        var out=new LinkedHashMap<Path,String>();
        try(var files=Files.walk(root)){
            for(var path:files.filter(p->p.toString().endsWith(".mca")).toList())
                out.put(root.relativize(path),HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path))));
        }
        return out;
    }
}
