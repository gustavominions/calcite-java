package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Native clone runs real barrier and final publications, copies only the
 * live scheduled block queue, and saves copied rows without moving source
 * or duplicating a previously scheduled destination. */
public final class StockNativeCloneOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static final int AIR=state("air"),STONE=state("stone"),COBBLE=state("cobblestone"),DIRT=state("dirt"),BARRIER=state("barrier");
    private static BlockPos at(int x){return new BlockPos(x,80,8);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private record Update(BlockPos pos,int state,int flags){}
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("native-clone-owner");var root=temp.resolve("world");
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            var updates=new ArrayList<Update>();var ref=new LivePlayWorld[1];
            var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(
                    Path.class,PinnedVanillaRegistrySnapshot.class,LiveBlockPublications.class,
                    java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
            ctor.setAccessible(true);
            var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,new LiveBlockPublications(),
                    (java.util.function.BiConsumer<String,calcite.world.LiveChunkEditor.Edit>)(dim,edit)->{
                        if(DIM.equals(dim)&&edit.block()!=null&&ref[0]!=null){
                            var p=calcite.world.BlockPos.unpack(edit.block().packedPosition());
                            updates.add(new Update(new BlockPos(p.x(),p.y(),p.z()),edit.block().stateId(),ref[0].updateFlags()));
                        }
                    },(java.util.function.BooleanSupplier)()->true,true);
            int stoneKind,cobbleKind;
            try(var save=SavedWorldStart.open(root);var owner=factory.open(save)){
                save.registry(registry);owner.bindEntityIds(new StockEntityIds(),12345L);owner.bindFunctionRunner(ignored->{});
                owner.stockGameRules().set("spawn_mobs",0);owner.stockGameRules().set("random_tick_speed",0);
                var level=owner.level(DIM);var holds=new ArrayList<AutoCloseable>();
                try{
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)holds.add(level.holdSpawn(new ChunkPos(x,z)));
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
                    level.promoteWaitingBodies();level.settleBetweenTicks();owner.tick();
                    var hooks=owner.liveHooks(DIM).orElseThrow();var live=hooks.world();ref[0]=live;
                    stoneKind=hooks.blocks().blockKind(STONE);cobbleKind=hooks.blocks().blockKind(COBBLE);
                    live.replace(at(4),STONE);live.replace(at(5),COBBLE);live.replace(at(10),STONE);live.replace(at(11),DIRT);live.replace(at(12),DIRT);
                    live.scheduleBlock(stoneKind,at(4),123,-1);live.scheduleBlock(cobbleKind,at(5),77,2);
                    live.scheduleBlock(stoneKind,at(10),777,0);live.scheduleFluid(1,at(4),333,0);
                    var sourceTicks=live.cloneBlockTickCut(at(4),at(6),6,0,0).orElseThrow();
                    eq(sourceTicks.size(),2);eq(live.hasBlockTick(stoneKind,at(4)),true);
                    var player=StockLocalCommandInputTest.player(new Vec3(4.5,80,4.5),0,0);
                    var pose=StockCommandPose.player(player);
                    updates.clear();
                    var command="clone 4 80 8 6 80 8 10 80 8 replace normal";
                    var outcome=StockWorldCommands.outcomeAt(command,2,false,pose,owner,true).orElseThrow();
                    eq(outcome.success(),true);eq(outcome.result(),3);eq(outcome.packets(),List.of());
                    eq(updates,List.of(new Update(at(12),BARRIER,834),new Update(at(11),BARRIER,834),new Update(at(10),BARRIER,834),
                            new Update(at(10),STONE,2),new Update(at(11),COBBLE,2),new Update(at(12),AIR,2)));
                    var copied=live.cloneBlockTickCut(at(10),at(12),0,0,0).orElseThrow();
                    eq(copied.size(),2);
                    var sourceCobble=sourceTicks.stream().filter(t->t.kind()==cobbleKind).findFirst().orElseThrow();
                    var targetCobble=copied.stream().filter(t->t.kind()==cobbleKind).findFirst().orElseThrow();
                    eq(targetCobble.trigger(),sourceCobble.trigger());eq(targetCobble.priority(),sourceCobble.priority());
                    var targetStone=copied.stream().filter(t->t.kind()==stoneKind).findFirst().orElseThrow();
                    eq(targetStone.trigger()-live.gameTime(),777L);eq(targetStone.priority(),0);
                    long low=sourceTicks.stream().mapToLong(t->t.order()).min().orElseThrow();
                    long high=sourceTicks.stream().mapToLong(t->t.order()).max().orElseThrow();
                    eq(targetCobble.order(),sourceCobble.order()-low+high+1);
                    eq(live.cloneBlockTickCut(at(4),at(6),0,0,0).orElseThrow(),sourceTicks);
                    updates.clear();
                    eq(StockWorldCommands.outcomeAt("clone 4 80 8 5 80 8 5 80 8 replace normal",2,false,pose,owner,true).orElseThrow().success(),false);
                    eq(updates,List.of());
                    eq(StockWorldCommands.outcomeAt("clone 4 80 8 5 80 8 5 80 8 replace force",2,false,pose,owner,true).orElseThrow().result(),2);
                    eq(live.state(at(4)).orElseThrow(),STONE);eq(live.state(at(5)).orElseThrow(),STONE);eq(live.state(at(6)).orElseThrow(),COBBLE);
                    eq(live.hasBlockTick(stoneKind,at(5)),true);eq(live.hasBlockTick(cobbleKind,at(6)),true);
                    // Native move clears selected source rows and retains the
                    // saved source scheduled queue while copying its rows.
                    eq(StockWorldCommands.outcomeAt("clone 10 80 8 11 80 8 7 80 8 replace move",2,false,pose,owner,true).orElseThrow().result(),2);
                    eq(live.state(at(10)).orElseThrow(),AIR);eq(live.state(at(11)).orElseThrow(),AIR);
                    eq(live.state(at(7)).orElseThrow(),STONE);eq(live.state(at(8)).orElseThrow(),COBBLE);
                    eq(live.hasBlockTick(stoneKind,at(10)),true);eq(live.hasBlockTick(cobbleKind,at(8)),true);
                    eq(StockWorldCommands.outcomeAt(command,1,false,pose,owner,true),Optional.empty());
                }finally{for(var h:holds)h.close();}
            }
            try(var region=AnvilRegionFile.openReadOnly(root.resolve("dimensions/minecraft/overworld/region"),0,0)){
                var doc=ChunkNbtDocument.readFrom(region,CENTER).orElseThrow();var world=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true)).world();
                eq(world.block(4,80,8),STONE);eq(world.block(5,80,8),STONE);eq(world.block(6,80,8),COBBLE);
                eq(world.block(7,80,8),STONE);eq(world.block(8,80,8),COBBLE);eq(world.block(10,80,8),AIR);eq(world.block(11,80,8),AIR);
                var blockTicks=(ListTag)doc.tag().children().get("block_ticks");var fluidTicks=(ListTag)doc.tag().children().get("fluid_ticks");
                eq(blockTicks.elements().size(),8);eq(fluidTicks.elements().size(),1);
                var row=(CompoundTag)fluidTicks.elements().getFirst();eq(row.children().get("x"),new IntTag(4));
                var stone=(CompoundTag)blockTicks.elements().stream().map(t->(CompoundTag)t).filter(t->new IntTag(10).equals(t.children().get("x"))).findFirst().orElseThrow();
                eq(stone.children().get("t"),new IntTag(777));eq(stone.children().get("p"),new IntTag(0));
            }
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
