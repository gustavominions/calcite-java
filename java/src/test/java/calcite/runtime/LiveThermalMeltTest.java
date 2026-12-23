package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class LiveThermalMeltTest {
    private static final List<String> WORLDS=List.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end");
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int ICE=state("ice"),WATER=state("water"),SNOW=state("snow"),GLOW=state("glowstone"),AIR=state("air");
    private static final int SNOW_FOUR=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:snow"),
            "properties",new CompoundTag(Map.of("layers",new StringTag("4"))))));
    private static final int THRESHOLD=11-LightStates.vanilla26_4_1().dampening(ICE);
    private static final class NoRandom extends Random{
        @Override protected int next(int bits){throw new AssertionError("unexpected natural melt RNG draw");}
    }
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static BlockPos at(int x,int z){return new BlockPos(COLUMN.x()*16+x,64,COLUMN.z()*16+z);}
    private static final BlockPos ICE_AT=at(4,4),SNOW_AT=at(4,11),SUPPRESSED_AT=at(4,7);
    private static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    private static void expected(LivePlayWorld world,BlockPos p,int s){check(world.state(p).orElseThrow()==s,"state "+p+" = "+R.commandText(world.state(p).orElseThrow()));}
    private static Path terrain(Path root,String name){return root.resolve("dimensions/minecraft/"+name.substring(10)+"/region");}
    private static void fixture(Path root,String dim)throws Exception{
        var dir=Files.createDirectories(terrain(root,dim));var doc=ChunkNbtDocument.createFull(COLUMN,dim.equals(WORLDS.getFirst())?-4:0);
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        doc=doc.withTag(new CompoundTag(fields));
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
        palette.set(ICE_AT.x()&15,0,ICE_AT.z()&15,ICE);
        palette.set(SNOW_AT.x()&15,0,SNOW_AT.z()&15,SNOW);
        palette.set(SUPPRESSED_AT.x()&15,0,SUPPRESSED_AT.z()&15,SNOW_FOUR);
        var section=ChunkSectionNbt.create(4).withPalette(palette.kind(),R.blockStates(),palette);
        doc=doc.withSection(section);
        try(var region=AnvilRegionFile.open(dir,COLUMN.regionX(),COLUMN.regionZ(),true)){
            doc.writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    private static BlockPos light(TicketedStockLevel level,LivePlayWorld world,BlockPos p,int wanted)throws Exception{
        for(int d=1;d<=9;d++){
            var source=p.offset(d,0,0);
            check(world.state(source).orElseThrow()==AIR,"light fixture air");
            check(world.replace(source,GLOW).isPresent(),"place glowstone");
            if(level.light(p,false)==wanted)return source;
            check(world.replace(source,AIR).isPresent(),"retire candidate light");
        }
        throw new AssertionError("could not obtain block light "+wanted+" at "+p);
    }
    private static void melt(Path root,PreparedCohortService.TicketedWorld owner,String dim)throws Exception{
        var level=owner.level(dim);
        try(var hold=level.holdSpawn(COLUMN)){
            long stop=System.nanoTime()+30_000_000_000L;
            while(!level.available(COLUMN)){
                level.settleBetweenTicks();level.startWork(COLUMN,true);level.startWork(COLUMN,false);
                if(System.nanoTime()>stop)throw new AssertionError("held melt chunk did not arrive: "+dim);
                Thread.sleep(1);
            }
            var live=owner.liveHooks(dim).orElseThrow();var world=live.world();var rng=new NoRandom();
            var items=owner.liveItems(dim).orElseThrow();
            int count=items.views().size();
            var threshold=light(level,world,ICE_AT,THRESHOLD);
            live.randomTick(ICE_AT,rng);expected(world,ICE_AT,ICE);
            check(world.replace(threshold,AIR).isPresent(),"remove exact threshold light");
            var warm=light(level,world,ICE_AT,THRESHOLD+1);
            live.randomTick(ICE_AT,rng);expected(world,ICE_AT,dim.equals(WORLDS.get(1))?AIR:WATER);
            check(world.replace(warm,AIR).isPresent(),"retire warm ice light");
            var snowThreshold=light(level,world,SNOW_AT,11);
            live.randomTick(SNOW_AT,rng);expected(world,SNOW_AT,SNOW);
            check(world.replace(snowThreshold,AIR).isPresent(),"remove threshold snow light");
            warm=light(level,world,SNOW_AT,12);
            live.randomTick(SNOW_AT,rng);expected(world,SNOW_AT,AIR);
            check(world.replace(warm,AIR).isPresent(),"retire warm snow light");
            // The native stock snow loot requires an entity. Neither natural ice
            // melt nor melting snow may invent snowballs or an ice item.
            check(items.views().size()==count,"natural melt emitted an item");
            owner.stockGameRules().set("block_drops",0);
            var suppress=light(level,world,SUPPRESSED_AT,12);
            live.randomTick(SUPPRESSED_AT,rng);expected(world,SUPPRESSED_AT,AIR);
            check(items.views().size()==count,"suppressed melt emitted an item");
            check(world.replace(suppress,AIR).isPresent(),"retire suppressed snow light");
            owner.stockGameRules().set("block_drops",1);
        }
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-thermal-melt");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            for(String dim:WORLDS)fixture(root,dim);
            try(var save=SavedWorldStart.open(root)){
                var pubs=new LiveBlockPublications();
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(
                        Path.class,PinnedVanillaRegistrySnapshot.class,LiveBlockPublications.class,
                        java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                        (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,edit)->{},
                        (java.util.function.BooleanSupplier)()->true,true);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);
                    for(String dim:WORLDS)melt(root,owner,dim);
                }
            }
            for(String dim:WORLDS){
                try(var reopened=AnvilRegionFile.openReadOnly(terrain(root,dim),COLUMN.regionX(),COLUMN.regionZ())){
                    var doc=ChunkNbtDocument.read(reopened.read(COLUMN).orElseThrow());
                    var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                    check(palette.get(4,0,4)==(dim.equals(WORLDS.get(1))?AIR:WATER)
                            &&palette.get(4,0,11)==AIR&&palette.get(4,0,7)==AIR,"saved natural melt "+dim);
                }
                var entityDir=root.resolve("dimensions/minecraft/"+dim.substring(10)+"/entities");
                if(Files.isDirectory(entityDir))check(new ItemEntityAnvil(entityDir).read(COLUMN).entities().isEmpty(),"invented saved loot");
            }
            System.out.println("stock ice/snow melt: exact block-light threshold "+THRESHOLD+"/11, Overworld/Nether/End, no natural loot, block_drops=0, physical Anvil reopens");
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
