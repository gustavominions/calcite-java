package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.PlayDiggingBinding;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class LivePairedPlantsTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),DIRT=state("dirt"),
            FARMLAND=state("farmland"),GLOW=state("glowstone");
    private static final BlockPos GROW=at(2,2),DARK=at(8,2),EARLY=at(13,2),
            COCOA=at(2,10),BAD_COCOA=at(8,10);
    private record Edit(BlockPos pos,int flags){}
    private static final class Roll extends Random {
        boolean took;
        @Override protected int next(int bits){throw new AssertionError("unexpected random bits");}
        @Override public int nextInt(int bound){check(!took&&bound==13,"native pitcher growth bound "+bound);took=true;return 0;}
        void done(){check(took,"missing native pitcher draw");}
    }
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int pitcher(int age,boolean upper){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:pitcher_crop"),
            "properties",new CompoundTag(Map.of("age",new StringTag(""+age),"half",new StringTag(upper?"upper":"lower"))))));}
    private static int cocoa(int age,String facing){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:cocoa"),
            "properties",new CompoundTag(Map.of("age",new StringTag(""+age),"facing",new StringTag(facing))))));}
    private static BlockPos at(int x,int z){return new BlockPos(COLUMN.x()*16+x,64,COLUMN.z()*16+z);}
    private static void check(boolean ok,String s){if(!ok)throw new AssertionError(s);}
    private static void put(LivePlayWorld world,BlockPos p,int s)throws Exception{
        if(world.state(p).orElseThrow()!=s)check(world.replace(p,s,3).isPresent(),"place "+p);
    }
    private static void expected(LivePlayWorld w,BlockPos p,int s){
        check(w.state(p).orElseThrow()==s,"state "+p+" "+R.commandText(w.state(p).orElseThrow()));
    }
    private static void grow(LiveSimulationHooks live,BlockPos p){var r=new Roll();live.randomTick(p,r);r.done();}
    private static void physical(Path dir,BlockPos p,int state)throws Exception{
        try(var f=AnvilRegionFile.openReadOnly(dir,COLUMN.regionX(),COLUMN.regionZ())){
            var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
            var palette=doc.section(p.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
            check(palette.get(p.x()&15,p.y()&15,p.z()&15)==state,"physical intermediate "+p);
        }
    }
    private static boolean event(List<LiveBlockPublications.Packet> packets,BlockPos pos,int state){
        byte[] wanted=PlayDiggingBinding.levelEvent(2001,pos,state,false);
        return packets.stream().anyMatch(p->Arrays.equals(p.body(),wanted));
    }
    private static int count(LiveItemEntities items,String item){
        int id=StockItemData.id("minecraft:"+item);
        return items.views().stream().filter(v->v.stack().item()==id).mapToInt(v->v.stack().count()).sum();
    }
    private static void fixture(Path region)throws Exception{
        var doc=ChunkNbtDocument.createFull(COLUMN,0);var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));
        doc=doc.withTag(new CompoundTag(tags)).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,
                R.blockStates(),new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0)));
        try(var f=AnvilRegionFile.open(region,COLUMN.regionX(),COLUMN.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-paired-plants");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var region=Files.createDirectories(root.resolve("dimensions/minecraft/the_nether/region"));
            fixture(region);
            try(var save=SavedWorldStart.open(root)){
                var pubs=new LiveBlockPublications();var published=new ArrayList<Edit>();var worldRef=new LivePlayWorld[1];
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(
                        Path.class,PinnedVanillaRegistrySnapshot.class,LiveBlockPublications.class,
                        java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                        (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,edit)->{
                            if(edit.block()!=null&&worldRef[0]!=null){var p=calcite.world.BlockPos.unpack(edit.block().packedPosition());published.add(new Edit(new BlockPos(p.x(),p.y(),p.z()),worldRef[0].updateFlags()));}
                        },(java.util.function.BooleanSupplier)()->true,true);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);var level=owner.level(WORLD);
                    try(var hold=level.holdSpawn(COLUMN)){
                        long stop=System.nanoTime()+30_000_000_000L;
                        while(!level.available(COLUMN)){
                            level.settleBetweenTicks();level.startWork(COLUMN,true);level.startWork(COLUMN,false);
                            if(System.nanoTime()>stop)throw new AssertionError("held crop chunk not arrived");Thread.sleep(1);
                        }
                        var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                        var items=owner.liveItems(WORLD).orElseThrow();
                        var live=owner.liveHooks(WORLD).orElseThrow();
                        var upper=GROW.offset(0,1,0);put(world,GROW.offset(1,0,1),GLOW);
                        put(world,GROW.offset(0,-1,0),FARMLAND);put(world,GROW,pitcher(2,false));
                        check(level.light(GROW,false)>=8,"growing pitcher bright");
                        published.clear();grow(live,GROW);
                        expected(world,GROW,pitcher(3,false));expected(world,upper,pitcher(3,true));
                        check(published.equals(List.of(new Edit(GROW,2),new Edit(upper,3))),"native stage3 ordered writes "+published);
                        physical(region,GROW,pitcher(3,false));physical(region,upper,pitcher(3,true));
                        published.clear();grow(live,GROW);
                        expected(world,GROW,pitcher(4,false));expected(world,upper,pitcher(4,true));
                        check(published.equals(List.of(new Edit(GROW,2),new Edit(upper,3))),"native stage4 permits partner's old age");
                        physical(region,GROW,pitcher(4,false));physical(region,upper,pitcher(4,true));
                        pubs.drain();put(world,upper,AIR);
                        expected(world,GROW,AIR);expected(world,upper,AIR);
                        check(event(pubs.drain(),GROW,pitcher(4,false))&&count(items,"pitcher_plant")==1,"upper loss yields one actual mature lower loot");
                        put(world,GROW.offset(1,0,1),AIR);
                        var otherUpper=DARK.offset(0,1,0);var light=DARK.offset(1,0,1);
                        put(world,light,GLOW);put(world,DARK.offset(0,-1,0),FARMLAND);
                        put(world,DARK,pitcher(3,false));put(world,otherUpper,pitcher(3,true));
                        put(world,light,AIR);check(level.light(DARK,false)<8,"dark paired fixture");
                        put(world,otherUpper.offset(0,0,1),STONE);
                        expected(world,DARK,pitcher(3,false));expected(world,otherUpper,pitcher(3,true));
                        pubs.drain();put(world,DARK.offset(-1,0,0),STONE);
                        expected(world,DARK,AIR);expected(world,otherUpper,AIR);
                        var effects=pubs.drain();
                        check(event(effects,DARK,pitcher(3,false))&&event(effects,otherUpper,pitcher(3,true))
                                &&count(items,"pitcher_pod")==1,"lower light loss destroys pair but only lower drops pod");
                        var soilLost=at(12,8);var soilUpper=soilLost.offset(0,1,0);
                        put(world,soilLost.offset(1,0,0),GLOW);put(world,soilLost.offset(0,-1,0),FARMLAND);
                        put(world,soilLost,pitcher(4,false));put(world,soilUpper,pitcher(4,true));pubs.drain();
                        put(world,soilLost.offset(0,-1,0),DIRT);expected(world,soilLost,AIR);expected(world,soilUpper,AIR);
                        var soilEffects=pubs.drain();
                        check(event(soilEffects,soilLost,pitcher(4,false))&&event(soilEffects,soilUpper,pitcher(4,true))
                                &&count(items,"pitcher_plant")==2,"paired soil loss drops only mature lower");
                        owner.stockGameRules().set("block_drops",0);
                        put(world,EARLY.offset(-1,0,1),GLOW);put(world,EARLY.offset(0,-1,0),FARMLAND);
                        put(world,EARLY,pitcher(2,false));put(world,EARLY.offset(0,1,0),STONE);
                        expected(world,EARLY,pitcher(2,false));published.clear();grow(live,EARLY);
                        expected(world,EARLY,pitcher(2,false));check(published.isEmpty(),"early unpaired survives, blocked stage3 no write");
                        pubs.drain();put(world,EARLY.offset(0,-1,0),DIRT);expected(world,EARLY,AIR);
                        check(event(pubs.drain(),EARLY,pitcher(2,false))&&count(items,"pitcher_pod")==1,"early soil loss suppressed");
                        owner.stockGameRules().set("block_drops",1);
                        int cocoa=cocoa(2,"east");var support=COCOA.offset(1,0,0);
                        put(world,support,state("stripped_jungle_log"));put(world,COCOA,cocoa);
                        put(world,COCOA.offset(0,0,-1),STONE);expected(world,COCOA,cocoa);
                        for(String log:List.of("jungle_wood","stripped_jungle_wood","jungle_log")){
                            put(world,support,state(log));expected(world,COCOA,cocoa);
                        }
                        pubs.drain();put(world,support,state("spruce_log"));expected(world,COCOA,AIR);
                        check(event(pubs.drain(),COCOA,cocoa)&&count(items,"cocoa_beans")==3,"actual mature cocoa loot from lost facing support");
                        int invalid=cocoa(1,"south");put(world,BAD_COCOA,invalid);
                        put(world,BAD_COCOA.offset(-1,0,0),STONE);expected(world,BAD_COCOA,invalid);
                        owner.stockGameRules().set("block_drops",0);pubs.drain();
                        put(world,BAD_COCOA.offset(0,0,1),STONE);expected(world,BAD_COCOA,AIR);
                        check(event(pubs.drain(),BAD_COCOA,invalid)&&count(items,"cocoa_beans")==3,"only facing update breaks cocoa, suppressed");
                    }
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                check(palette.get(2,0,2)==AIR&&palette.get(2,1,2)==AIR&&palette.get(8,0,2)==AIR
                        &&palette.get(8,1,2)==AIR&&palette.get(13,0,2)==AIR&&palette.get(2,0,10)==AIR
                        &&palette.get(8,0,10)==AIR&&palette.get(12,0,8)==AIR&&palette.get(12,1,8)==AIR,"physical pair/support removals");
            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().size()==4,"physical two pitcher plants, pod and cocoa stack");
            System.out.println("native pitcher/cocoa: age3/4 paired flags, upper loss and dark/unsupported lower pair removal, early single/blocked growth, facing-only jungle support, one lower loot and actual cocoa drops/suppression, Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
