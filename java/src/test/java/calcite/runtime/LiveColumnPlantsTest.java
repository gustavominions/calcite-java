package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.PlayDiggingBinding;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class LiveColumnPlantsTest {
    private static final String WORLD="minecraft:overworld";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int CACTUS=state("cactus"),CANE=state("sugar_cane"),DIRT=state("dirt"),
            SAND=state("sand"),WATER=state("water"),AIR=state("air"),STONE=state("stone"),FROSTED=state("frosted_ice"),
            FLOWER=state("cactus_flower");
    private static final BlockPos BLOCKED=at(2,2),FLOWERING=at(6,2),GROWING=at(11,2),
            CANE_LOST=at(2,10),CACTUS_LOST=at(8,10),SUPPRESSED=at(13,10);
    private static final class Draw extends Random{
        int rest;
        Draw(int count){rest=count;}
        @Override protected int next(int bits){throw new AssertionError("unexpected random bits");}
        @Override public double nextDouble(){check(rest>0,"unexpected flower draw");rest--;return .1;}
        void done(){check(rest==0,"unconsumed flower chance");}
    }
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int age(String name,int n){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),
            "properties",new CompoundTag(Map.of("age",new StringTag(""+n))))));}
    private static BlockPos at(int x,int z){return new BlockPos(COLUMN.x()*16+x,64,COLUMN.z()*16+z);}
    private static void check(boolean ok,String s){if(!ok)throw new AssertionError(s);}
    private static void put(LivePlayWorld world,BlockPos p,int s)throws Exception{
        if(world.state(p).orElseThrow()!=s)check(world.replace(p,s,3).isPresent(),"place "+p);
    }
    private static void expected(LivePlayWorld w,BlockPos p,int s){
        check(w.state(p).orElseThrow()==s,"state "+p+" "+R.commandText(w.state(p).orElseThrow()));
    }
    private static void plant(LivePlayWorld w,BlockPos p,int s,int soil)throws Exception{
        put(w,p.offset(0,-1,0),soil);put(w,p,s);
    }
    private static void cane(LivePlayWorld w,BlockPos p,int s,int adjacent)throws Exception{
        put(w,p.offset(0,-1,0),DIRT);put(w,p.offset(1,-1,0),adjacent);put(w,p,s);
    }
    private static void random(LiveSimulationHooks live,BlockPos p,int draws){
        var random=new Draw(draws);live.randomTick(p,random);random.done();
    }
    private static boolean event(List<LiveBlockPublications.Packet> packets,BlockPos pos,int state){
        byte[] wanted=PlayDiggingBinding.levelEvent(2001,pos,state,false);
        return packets.stream().anyMatch(p->Arrays.equals(p.body(),wanted));
    }
    private static int count(LiveItemEntities items,String item){
        int id=StockItemData.id("minecraft:"+item);
        return items.views().stream().filter(v->v.stack().item()==id).mapToInt(v->v.stack().count()).sum();
    }
    private static void fixture(Path region,ChunkPos pos)throws Exception{
        var doc=ChunkNbtDocument.createFull(pos,-4);
        var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
        doc=doc.withTag(new CompoundTag(tags)).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,
                R.blockStates(),new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0)));
        try(var f=AnvilRegionFile.open(region,pos.regionX(),pos.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-column-plants");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var region=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
            for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)fixture(region,new ChunkPos(COLUMN.x()+dx,COLUMN.z()+dz));
            try(var save=SavedWorldStart.open(root)){
                var pubs=new LiveBlockPublications();var published=new ArrayList<BlockPos>();
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(
                        Path.class,PinnedVanillaRegistrySnapshot.class,LiveBlockPublications.class,
                        java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                        (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,edit)->{
                            if(edit.block()!=null){var p=calcite.world.BlockPos.unpack(edit.block().packedPosition());published.add(new BlockPos(p.x(),p.y(),p.z()));}
                        },(java.util.function.BooleanSupplier)()->true,true);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);owner.bindFunctionRunner(ignored->{});
                    owner.stockGameRules().set("random_tick_speed",0);owner.stockGameRules().set("spawn_mobs",0);
                    var level=owner.level(WORLD);
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COLUMN,new Ticket(Type.FORCED,31))));
                    level.settleBetweenTicks();
                    for(var p:level.fullDemand().stream().filter(p->Math.abs(p.x()-COLUMN.x())<=2&&Math.abs(p.z()-COLUMN.z())<=2).toList()){
                        long stop=System.nanoTime()+10_000_000_000L;
                        while(!level.available(p)){
                            level.startWork(p,true);level.startWork(p,false);
                            if(System.nanoTime()>stop)throw new AssertionError("saved column load "+p);
                            Thread.sleep(1);
                        }
                    }
                    level.promoteWaitingBodies();level.settleBetweenTicks();owner.tick();
                    check(level.blocksTicking(COLUMN),"real ticking body");
                    var live=owner.liveHooks(WORLD).orElseThrow();var world=live.world();var items=owner.liveItems(WORLD).orElseThrow();
                    plant(world,BLOCKED,age("cactus",8),SAND);
                    put(world,BLOCKED.offset(0,2,0),WATER);published.clear();
                    random(live,BLOCKED,0);expected(world,BLOCKED,age("cactus",9));expected(world,BLOCKED.offset(0,1,0),AIR);
                    check(!published.contains(BLOCKED),"hidden age increment not sent");
                    plant(world,FLOWERING,age("cactus",8),SAND);published.clear();
                    random(live,FLOWERING,1);expected(world,FLOWERING,age("cactus",9));expected(world,FLOWERING.offset(0,1,0),FLOWER);
                    check(published.contains(FLOWERING.offset(0,1,0))&&!published.contains(FLOWERING),"visible flower, hidden age");
                    cane(world,GROWING,age("sugar_cane",15),FROSTED);published.clear();
                    random(live,GROWING,0);expected(world,GROWING,CANE);expected(world,GROWING.offset(0,1,0),CANE);
                    check(published.contains(GROWING.offset(0,1,0))&&!published.contains(GROWING),"visible new cane, hidden reset");
                    cane(world,CANE_LOST,CANE,FROSTED);
                    var beside=CANE_LOST.offset(-1,0,0);put(world,beside,STONE);
                    check(!world.hasBlockTick(CANE,CANE_LOST),"frosted adjacent support");
                    put(world,CANE_LOST.offset(1,-1,0),AIR);put(world,beside,AIR);
                    check(world.hasBlockTick(CANE,CANE_LOST),"unsupported cane scheduled");
                    plant(world,CACTUS_LOST,CACTUS,SAND);var cactusSide=CACTUS_LOST.offset(1,0,0);
                    put(world,cactusSide,STONE);check(world.hasBlockTick(CACTUS,CACTUS_LOST),"unsupported cactus scheduled");
                    put(world,cactusSide,AIR);pubs.drain();
                    owner.tick();
                    expected(world,CANE_LOST,AIR);expected(world,CACTUS_LOST,CACTUS);
                    var effects=pubs.drain();check(event(effects,CANE_LOST,CANE)&&!event(effects,CACTUS_LOST,CACTUS),"break only still-invalid plant");
                    check(count(items,"sugar_cane")==1&&count(items,"cactus")==0,"real cane loot only");
                    put(world,cactusSide,STONE);check(world.hasBlockTick(CACTUS,CACTUS_LOST),"cactus rescheduled");
                    owner.tick();expected(world,CACTUS_LOST,AIR);
                    check(event(pubs.drain(),CACTUS_LOST,CACTUS)&&count(items,"cactus")==1,"real cactus event and loot");
                    var slab=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:oak_slab"),
                            "properties",new CompoundTag(Map.of("waterlogged",new StringTag("true"))))));
                    cane(world,SUPPRESSED,CANE,slab);put(world,SUPPRESSED.offset(-1,0,0),STONE);
                    check(!world.hasBlockTick(CANE,SUPPRESSED),"waterlogged neighbor supports cane");
                    owner.stockGameRules().set("block_drops",0);put(world,SUPPRESSED.offset(0,-1,0),AIR);
                    check(world.hasBlockTick(CANE,SUPPRESSED),"missing substrate scheduled");
                    owner.tick();expected(world,SUPPRESSED,AIR);
                    check(count(items,"sugar_cane")==1&&event(pubs.drain(),SUPPRESSED,CANE),"suppressed loot but actual break");
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                check(palette.get(2,0,2)==age("cactus",9)&&palette.get(2,1,2)==AIR
                        &&palette.get(6,0,2)==age("cactus",9)&&palette.get(6,1,2)==FLOWER
                        &&palette.get(11,0,2)==CANE&&palette.get(11,1,2)==CANE
                        &&palette.get(2,0,10)==AIR&&palette.get(8,0,10)==AIR&&palette.get(13,0,10)==AIR,
                        "physical hidden ages, growth, support breaks");
            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities")).read(COLUMN);
            check(entities.entities().size()==2,"physical natural cane/cactus drops");
            System.out.println("native cactus/cane: liquid above flower rejects no draw, inclusive chance, hidden ages, one-tick support recheck, frosted/waterlogged support, real loot and suppression, Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
