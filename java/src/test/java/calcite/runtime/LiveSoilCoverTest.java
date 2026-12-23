package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.Vec3;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class LiveSoilCoverTest {
    private static final String WORLD="minecraft:overworld";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int FARMLAND=state("farmland"),PATH=state("dirt_path"),DIRT=state("dirt"),
            AIR=state("air"),STONE=state("stone"),GATE=state("oak_fence_gate");
    private static final int WET=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:farmland"),
            "properties",new CompoundTag(Map.of("moisture",new StringTag("7"))))));
    private static final BlockPos FARM=at(2,2),RECOVER=at(6,2),PATH_RECOVER=at(10,2),PATH_COVER=at(14,2),
            FARM_GATE=at(2,8),PATH_GATE=at(6,8),SIDE=at(10,8),STALE=at(14,8),PENDING=at(6,13);
    private record Edit(BlockPos pos,int state,int flags){}
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static BlockPos at(int x,int z){return new BlockPos(COLUMN.x()*16+x,64,COLUMN.z()*16+z);}
    private static void check(boolean ok,String s){if(!ok)throw new AssertionError(s);}
    private static void put(LivePlayWorld world,BlockPos p,int s,int flags)throws Exception{
        if(world.state(p).orElseThrow()!=s)check(world.replace(p,s,flags).isPresent(),"place "+p);
    }
    private static void put(LivePlayWorld world,BlockPos p,int s)throws Exception{put(world,p,s,3);}
    private static void expected(LivePlayWorld world,BlockPos p,int s){
        check(world.state(p).orElseThrow()==s,"state "+p+" "+R.commandText(world.state(p).orElseThrow()));
    }
    private static void cover(LivePlayWorld world,BlockPos p,int s)throws Exception{put(world,p.offset(0,1,0),s);}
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
        var temp=Files.createTempDirectory("stock-soil-cover");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var region=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
            for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)fixture(region,new ChunkPos(COLUMN.x()+dx,COLUMN.z()+dz));
            try(var save=SavedWorldStart.open(root)){
                var pubs=new LiveBlockPublications();var published=new ArrayList<Edit>();var worldRef=new LivePlayWorld[1];
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(
                        Path.class,PinnedVanillaRegistrySnapshot.class,LiveBlockPublications.class,
                        java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                        (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,edit)->{
                            if(edit.block()!=null&&worldRef[0]!=null&&dim.equals(WORLD)){
                                var b=edit.block();var p=calcite.world.BlockPos.unpack(b.packedPosition());
                                published.add(new Edit(new BlockPos(p.x(),p.y(),p.z()),b.stateId(),worldRef[0].updateFlags()));
                            }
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
                    var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                    var items=owner.liveItems(WORLD).orElseThrow();
                    for(var p:List.of(FARM,RECOVER,FARM_GATE,PENDING))put(world,p,WET);
                    for(var p:List.of(PATH_RECOVER,PATH_COVER,PATH_GATE,STALE))put(world,p,PATH);
                    // A gate is a permitted cover for both stock soil shapes.
                    cover(world,FARM_GATE,GATE);cover(world,PATH_GATE,GATE);
                    check(!world.hasBlockTick(FARMLAND,FARM_GATE)&&!world.hasBlockTick(PATH,PATH_GATE),"fence gates exempt");
                    // An unrelated side notification cannot turn an already covered plot into dirt.
                    put(world,SIDE.offset(0,1,0),STONE);put(world,SIDE,WET);put(world,SIDE.offset(1,0,0),STONE);
                    expected(world,SIDE,WET);check(!world.hasBlockTick(FARMLAND,SIDE),"side update no schedule");
                    // Ordinary item on the native 15/16 high surface. Check immediately in the
                    // actual realm's push-up callback, before block publication and item physics.
                    var dropped=items.drop(null,new Stack(StockItemData.id("minecraft:stick"),1,List.of()),
                            new Vec3(FARM.x()+.5,FARM.y()+.9375,FARM.z()+.5),new Vec3(0,0,0),10).orElseThrow();
                    var pushes=new ArrayList<BlockPos>();
                    owner.bindPlayerPushUp((dim,p)->{
                        check(dim.equals(WORLD),"actual realm");
                        check(world.state(p).orElseThrow()==(p.equals(FARM)?WET:PATH),"push before dirt mutation");
                        if(p.equals(FARM)){
                            var v=items.views().stream().filter(i->i.uuid().equals(dropped.uuid())).findFirst().orElseThrow();
                            check(v.position().y()==FARM.y()+1,"actual loose item lifted 1/16 before dirt");
                        }
                        pushes.add(p);
                    });
                    cover(world,FARM,STONE);cover(world,RECOVER,STONE);
                    cover(world,PATH_RECOVER,STONE);cover(world,PATH_COVER,STONE);cover(world,STALE,STONE);
                    check(world.hasBlockTick(FARMLAND,FARM)&&world.hasBlockTick(FARMLAND,RECOVER)
                            &&world.hasBlockTick(PATH,PATH_RECOVER)&&world.hasBlockTick(PATH,PATH_COVER)
                            &&world.hasBlockTick(PATH,STALE),"native overhead placement schedules");
                    expected(world,FARM,WET);expected(world,RECOVER,WET);expected(world,PATH_RECOVER,PATH);
                    cover(world,RECOVER,AIR);cover(world,PATH_RECOVER,AIR);
                    put(world,STALE,DIRT);published.clear();pushes.clear();
                    owner.tick();
                    expected(world,FARM,DIRT);expected(world,RECOVER,WET);expected(world,PATH_RECOVER,DIRT);
                    expected(world,PATH_COVER,DIRT);expected(world,FARM_GATE,WET);expected(world,PATH_GATE,PATH);
                    expected(world,SIDE,WET);expected(world,STALE,DIRT);
                    check(pushes.equals(List.of(FARM,PATH_RECOVER,PATH_COVER)),"ordered pushes only actual native conversions "+pushes);
                    check(published.stream().filter(e->e.state()==DIRT).toList().equals(List.of(
                            new Edit(FARM,DIRT,3),new Edit(PATH_RECOVER,DIRT,3),new Edit(PATH_COVER,DIRT,3))),"dirt publication flags and order "+published);
                    check(items.views().size()==1,"no artificial soil loot");
                    for(var p:List.of(FARM,RECOVER,PATH_RECOVER,PATH_COVER,STALE))
                        check(!world.hasBlockTick(p.equals(FARM)||p.equals(RECOVER)?FARMLAND:PATH,p),"one-shot tick retired "+p);
                    cover(world,PENDING,STONE);check(world.hasBlockTick(FARMLAND,PENDING),"pending physical tick");
                    expected(world,PENDING,WET);
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                check(palette.get(2,0,2)==DIRT&&palette.get(6,0,2)==WET&&palette.get(10,0,2)==DIRT&&palette.get(14,0,2)==DIRT
                        &&palette.get(2,0,8)==WET&&palette.get(6,0,8)==PATH&&palette.get(10,0,8)==WET
                        &&palette.get(14,0,8)==DIRT&&palette.get(6,0,13)==WET,"physical scheduled conversions");
                var rows=SavedChunkTicks.stockOwner().read(COLUMN,doc.tag()).blocks();
                var soil=rows.stream().filter(row->row.kind()==FARMLAND||row.kind()==PATH).toList();
                check(soil.size()==1&&soil.getFirst().position().equals(PENDING)&&soil.getFirst().kind()==FARMLAND
                        &&soil.getFirst().delay()==1&&soil.getFirst().priority()==0,"physical saved one-tick queue "+soil);
            }
            System.out.println("native farmland/path: one-tick cover schedule, farmland recheck, unconditional path tick, exact gate/side exclusions, kind fence, actual item push before flags3 conversion and Anvil queue");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
