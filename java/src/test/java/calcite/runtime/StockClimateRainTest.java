package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class StockClimateRainTest {
    private static final String DIM="minecraft:overworld", FROZEN="minecraft:frozen_ocean";
    private static final ChunkPos COLUMN=new ChunkPos(-4,-4);
    private static final BlockPos WARM=new BlockPos(-64,-61,-64), COLD=new BlockPos(-64,-61,-58);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static int farm(int moisture){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:farmland"),
                "properties",new CompoundTag(Map.of("moisture",new StringTag(Integer.toString(moisture)))))));
    }
    private static void equal(Object got,Object expected){if(!Objects.equals(got,expected))throw new AssertionError(got+" != "+expected);}
    private static void seed(Path root)throws Exception{
        var folder=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
        var doc=ChunkNbtDocument.createFull(COLUMN,-4);
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
        blocks.set(0,3,0,farm(3));blocks.set(0,3,6,farm(3));
        int frozen=R.biomes().decode(new StringTag(FROZEN));
        var biomes=new RuntimePalette(RuntimePalette.Kind.BIOMES,R.biomes().size(),frozen);
        var noise=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,R.biomes().size(),frozen);
        doc=doc.withTag(new CompoundTag(fields)).withSection(ChunkSectionNbt.create(-4)
                .withPalette(blocks.kind(),R.blockStates(),blocks)
                .withPalette(biomes.kind(),R.biomes(),biomes)
                .withPalette(noise.kind(),R.biomes(),noise)
                .withLight(true,new NibbleLayer(15)));
        try(var disk=AnvilRegionFile.open(folder,COLUMN.regionX(),COLUMN.regionZ(),true)){
            doc.writeTo(disk,AnvilCompression.DEFLATE,1);
        }
        var weather=new PreparedOverworldEnvironment.Weather(0,6000,6000,true,false,true);
        StockWeatherPersistence.capture(root.resolve("data/minecraft/weather.dat"),Map.of())
                .checkpoint(new SavedWorldWeather.Banks(weather,Map.of()),()->{});
    }
    public static void main(String[] args)throws Exception {
        var assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));
        var spawn=StockSpawnSettings.load(Path.of(System.getenv("CALCITE_TEST_SERVER_JAR")));
        equal(Float.floatToRawIntBits(StockClimateNoise.temperatureAt(0,true,-64,70,-64,63)),Float.floatToRawIntBits(.2f));
        equal(Float.floatToRawIntBits(StockClimateNoise.temperatureAt(0,true,-64,70,-58,63)),0);
        equal(Float.floatToRawIntBits(StockClimateNoise.temperatureAt(.3f,false,29999999,204,-100,63)),0x3e18bab2);
        equal(Float.floatToRawIntBits(StockClimateNoise.temperatureAt(.3f,false,29999999,200,-80,63)),0x3e1b6e9a);
        equal(spawn.rains(FROZEN,-64,70,-64,63),true);
        equal(spawn.rains(FROZEN,-64,70,-58,63),false);
        equal(spawn.rains("minecraft:old_growth_pine_taiga",29999999,204,-100,63),false);
        equal(spawn.rains("minecraft:old_growth_pine_taiga",29999999,200,-80,63),true);
        equal(spawn.rains("minecraft:desert",0,70,0,63),false);
        equal(spawn.rains("minecraft:snowy_plains",0,70,0,63),false);
        equal(spawn.rains("minecraft:plains",0,70,0,63),true);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("live-stock-climate-rain");
        try {
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);seed(root);
            try(var save=SavedWorldStart.open(root)){
                var pubs=new LiveBlockPublications();
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(Path.class,
                        PinnedVanillaRegistrySnapshot.class,LiveBlockPublications.class,java.util.function.BiConsumer.class,
                        java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                        (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,edit)->{},
                        (java.util.function.BooleanSupplier)()->true,true);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);
                    equal(owner.weatherLevels(DIM).orElseThrow().raining(),true);
                    var level=owner.level(DIM);
                    try(var hold=level.holdSpawn(COLUMN)){
                        long stop=System.nanoTime()+30_000_000_000L;
                        while(!level.available(COLUMN)){
                            level.settleBetweenTicks();level.startWork(COLUMN,true);level.startWork(COLUMN,false);
                            if(System.nanoTime()>stop)throw new AssertionError("column not held");
                            Thread.sleep(1);
                        }
                        var live=owner.liveHooks(DIM).orElseThrow();
                        for(var p:List.of(WARM,COLD)){
                            var above=p.offset(0,1,0);
                            equal(level.biome(above).orElseThrow(),FROZEN);
                            equal(level.skyExposed(above),true);
                            equal(level.light(above,true),15);
                            live.randomTick(p,new Random(){@Override protected int next(int b){throw new AssertionError("unexpected random draw");}});
                        }
                        equal(live.world().state(WARM).orElseThrow(),farm(7));
                        equal(live.world().state(COLD).orElseThrow(),farm(2));
                    }
                }
            }
            try(var region=AnvilRegionFile.openReadOnly(root.resolve("dimensions/minecraft/overworld/region"),COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.read(region.read(COLUMN).orElseThrow());
                var blocks=doc.section(-4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                equal(blocks.get(0,3,0),farm(7));equal(blocks.get(0,3,6),farm(2));
            }
            System.out.println("native climate: 4 exact float witnesses and actual contrasting rain-fed farmland persisted");
        } finally {
            try(var files=Files.walk(temp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}
