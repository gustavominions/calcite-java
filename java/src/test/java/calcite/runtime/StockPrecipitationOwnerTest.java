package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class StockPrecipitationOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos COLUMN=new ChunkPos(77,91);
    private static final ChunkPos WEST=new ChunkPos(76,91), NORTH=new ChunkPos(77,90), EAST=new ChunkPos(78,91);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int WATER=state("water"),ICE=state("ice"),EMPTY=state("cauldron"),
            LAVA=state("lava_cauldron"),P1=property("powder_snow_cauldron","level","1"),
            P2=property("powder_snow_cauldron","level","2"),P3=property("powder_snow_cauldron","level","3"),
            W1=property("water_cauldron","level","1"),W2=property("water_cauldron","level","2");
    private static void equal(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int property(String name,String key,String value){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),
                "properties",new CompoundTag(Map.of(key,new StringTag(value))))));
    }
    private static BlockPos pos(int x,int z){return new BlockPos(COLUMN.x()*16+x,-61,COLUMN.z()*16+z);}
    private static Path region(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static void weather(Path root,boolean raining)throws Exception{
        StockWeatherPersistence.capture(root.resolve("data/minecraft/weather.dat"),Map.of()).checkpoint(
                new SavedWorldWeather.Banks(new PreparedOverworldEnvironment.Weather(0,6000,6000,raining,false,true),Map.of()),()->{});
    }
    private static void seed(Path root)throws Exception{
        Files.createDirectories(region(root));
        var doc=ChunkNbtDocument.createFull(COLUMN,-4);
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
        // isolated, surrounded (including flowing and waterlogged), non-source, warm, light limits
        blocks.set(2,3,2,WATER);
        // A corner source stops on the first west air. A second source
        // reaches the east water and then north air.
        blocks.set(0,3,0,WATER);blocks.set(15,3,0,WATER);
        blocks.set(14,3,0,WATER);
        blocks.set(7,3,3,WATER);blocks.set(6,3,3,WATER);blocks.set(8,3,3,property("water","level","1"));
        blocks.set(7,3,2,property("oak_fence","waterlogged","true"));blocks.set(7,3,4,WATER);
        blocks.set(3,3,5,property("water","level","1"));blocks.set(12,3,3,WATER);
        blocks.set(4,3,2,WATER);blocks.set(4,3,5,WATER);
        blocks.set(2,3,9,EMPTY);blocks.set(4,3,9,EMPTY);
        blocks.set(10,3,9,EMPTY);blocks.set(12,3,9,EMPTY);
        blocks.set(2,3,14,state("stone"));blocks.set(4,3,14,state("honey_block"));blocks.set(6,3,14,ICE);blocks.set(8,3,14,state("barrier"));
        blocks.set(2,3,12,W2);blocks.set(4,3,12,P3);
        blocks.set(6,3,12,P1);blocks.set(8,3,12,LAVA);blocks.set(14,3,12,EMPTY);
        int cold=R.biomes().decode(new StringTag("minecraft:snowy_plains"));
        int warm=R.biomes().decode(new StringTag("minecraft:plains"));
        var biomes=new RuntimePalette(RuntimePalette.Kind.BIOMES,R.biomes().size(),cold);
        for(int[] q:new int[][]{{12,3},{10,9},{12,9}})biomes.set(q[0],4,q[1],warm);
        biomes.set(14,4,12,R.biomes().decode(new StringTag("minecraft:desert")));
        var noise=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,R.biomes().size(),cold);
        var light=new NibbleLayer(0);light.set(4,3,2,9);light.set(4,3,5,10);
        doc=doc.withTag(new CompoundTag(fields)).withSection(ChunkSectionNbt.create(-4)
                .withPalette(blocks.kind(),R.blockStates(),blocks).withPalette(biomes.kind(),R.biomes(),biomes)
                .withPalette(noise.kind(),R.biomes(),noise).withLight(false,light).withLight(true,new NibbleLayer(15)));
        try(var disk=AnvilRegionFile.open(region(root),COLUMN.regionX(),COLUMN.regionZ(),true)){
            doc.writeTo(disk,AnvilCompression.DEFLATE,1);
            for(var at:List.of(WEST,NORTH,EAST)){
                var adjacent=ChunkNbtDocument.createFull(at,-4);
                var attrs=new LinkedHashMap<>(adjacent.tag().children());attrs.put("isLightOn",new ByteTag((byte)1));
                var adjacentBlocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                if(at.equals(EAST))adjacentBlocks.set(0,3,0,WATER);
                adjacent.withTag(new CompoundTag(attrs)).withSection(ChunkSectionNbt.create(-4)
                        .withPalette(adjacentBlocks.kind(),R.blockStates(),adjacentBlocks)
                        .withLight(false,new NibbleLayer(0)).withLight(true,new NibbleLayer(15)))
                        .writeTo(disk,AnvilCompression.DEFLATE,1);
            }
        }
    }
    private static final class Draw extends Random{
        final ArrayDeque<Float> values=new ArrayDeque<>();
        Draw(float... draws){for(float f:draws)values.add(f);}
        @Override protected int next(int bits){throw new AssertionError("unexpected random draw");}
        @Override public float nextFloat(){if(values.isEmpty())throw new AssertionError("unexpected float");return values.removeFirst();}
        void done(){equal(values.size(),0);}
    }
    private static void tick(LiveSimulationHooks live,int x,int z,int expect,float... draws)throws Exception{
        var at=pos(x,z);var r=new Draw(draws);
        live.precipitate(at.x(),at.z(),r);r.done();
        equal(live.world().state(at).orElseThrow(),expect);
    }
    private static void exactReads(LiveSimulationHooks live,TicketedStockLevel level,int x,int z,int expect,List<String> want,float... draws)throws Exception{
        level.clearResidentReadSlots();
        tick(live,x,z,expect,draws);
        var got=level.residentReadStatusSlots().stream().map(s->{
            var pos=ChunkPos.unpack(s.key());
            return (s.biome()?"b":"f")+(pos.x()-COLUMN.x())+","+(pos.z()-COLUMN.z());
        }).toList();
        equal(got,want);
    }
    private static void cycle(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,boolean wet)throws Exception{
        try(var save=SavedWorldStart.open(root)){
            var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(Path.class,
                    PinnedVanillaRegistrySnapshot.class,LiveBlockPublications.class,java.util.function.BiConsumer.class,
                    java.util.function.BooleanSupplier.class,boolean.class);
            ctor.setAccessible(true);
            var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,new LiveBlockPublications(),
                    (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,edit)->{},
                    (java.util.function.BooleanSupplier)()->true,true);
            try(var owner=factory.open(save)){
                owner.bindEntityIds(new AtomicInteger()::incrementAndGet);
                equal(owner.weatherLevels(DIM).orElseThrow().raining(),wet);
                var level=owner.level(DIM);
                try(var hold=level.holdSpawn(COLUMN)){
                    long stop=System.nanoTime()+30_000_000_000L;
                    while(!level.available(COLUMN)){
                        level.settleBetweenTicks();level.startWork(COLUMN,true);level.startWork(COLUMN,false);
                        if(System.nanoTime()>stop)throw new AssertionError("column did not arrive");
                        Thread.sleep(1);
                    }
                    var live=owner.liveHooks(DIM).orElseThrow();
                    if(!wet){
                        equal(level.fullResident(WEST),false);
                        exactReads(live,level,0,0,WATER,List.of());
                        equal(level.fullResident(WEST),false);
                        for(var at:List.of(WEST,NORTH,EAST))StockLocalBlockCommandOwnerTest.load(level,at);
                        exactReads(live,level,0,0,ICE,List.of("f-1,0","b0,0","f0,0"));
                        exactReads(live,level,15,0,ICE,List.of("f0,-1","f1,0","b0,0","f0,0"));
                        exactReads(live,level,12,3,WATER,List.of("b0,0","f0,0"));
                        equal(level.light(pos(4,2),false),9);equal(level.light(pos(4,5),false),10);
                        tick(live,4,5,WATER);tick(live,4,2,ICE);
                        tick(live,2,2,ICE);tick(live,7,3,WATER);
                        tick(live,3,5,property("water","level","1"));tick(live,12,3,WATER);
                        tick(live,2,9,EMPTY);
                    }else{
                        tick(live,2,9,P1,.099f);tick(live,4,9,EMPTY,.1f);
                        exactReads(live,level,10,9,W1,List.of("b0,0","f0,0"),.049f);tick(live,12,9,EMPTY,.05f);
                        tick(live,2,12,W2,0);tick(live,4,12,P3,0);
                        tick(live,6,12,P2,0);tick(live,8,12,LAVA);tick(live,14,12,EMPTY);
                        owner.stockGameRules().set("max_snow_accumulation_height",0);
                        tick(live,2,14,state("stone"));equal(live.world().state(pos(2,14).offset(0,1,0)).orElseThrow(),0);
                        owner.stockGameRules().set("max_snow_accumulation_height",1);
                        tick(live,2,14,state("stone"));tick(live,4,14,state("honey_block"));
                        tick(live,6,14,ICE);tick(live,8,14,state("barrier"));
                        equal(live.world().state(pos(2,14).offset(0,1,0)).orElseThrow(),state("snow"));
                        equal(live.world().state(pos(4,14).offset(0,1,0)).orElseThrow(),state("snow"));
                        equal(live.world().state(pos(6,14).offset(0,1,0)).orElseThrow(),0);
                        equal(live.world().state(pos(8,14).offset(0,1,0)).orElseThrow(),0);
                    }
                }
            }
        }
    }
    public static void main(String[] args)throws Exception{
        var assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-precipitation");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);seed(root);
            weather(root,false);cycle(root,assets,registry,false);
            weather(root,true);cycle(root,assets,registry,true);
            try(var disk=AnvilRegionFile.openReadOnly(region(root),COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.read(disk.read(COLUMN).orElseThrow());
                var palette=doc.section(-4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                equal(palette.get(0,3,0),ICE);equal(palette.get(15,3,0),ICE);
                equal(palette.get(2,3,2),ICE);equal(palette.get(4,3,2),ICE);
                equal(palette.get(7,3,3),WATER);equal(palette.get(4,3,5),WATER);
                equal(palette.get(2,3,9),P1);equal(palette.get(10,3,9),W1);equal(palette.get(6,3,12),P2);
                equal(palette.get(2,4,14),state("snow"));equal(palette.get(4,4,14),state("snow"));
            }
        }finally{try(var files=Files.walk(temp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("dry freeze, wet cauldron, first snow layer, native held FULL/BIOMES seam and short circuit with physical reopen");
    }
}
