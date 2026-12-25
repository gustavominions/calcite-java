package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockRecipeUpdate.Heat;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class StockLateBlockEntityOrderTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos FIRE=new BlockPos(8,64,8),NOTE=new BlockPos(3,64,3);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static Stack stack(String name){return new Stack(StockItemData.id("minecraft:"+name),1,List.of());}
    private static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int fireState(){return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:campfire"),"properties",new CompoundTag(Map.of("facing",new StringTag("north"),"lit",new StringTag("true"),"signal_fire",new StringTag("false"),"waterlogged",new StringTag("false"))))));}
    private static void seed(Path root,Stack raw,int cook)throws Exception{
        SavedWorldStartTest.setUp(root);StockLocalBlockCommandOwnerTest.seed(root);
        try(var f=AnvilRegionFile.open(root.resolve("dimensions/minecraft/overworld/region"),0,0,false)){
            var doc=ChunkNbtDocument.readFrom(f,CENTER).orElseThrow();
            var p=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
            p.set(FIRE.x(),0,FIRE.z(),fireState());p.set(NOTE.x(),0,NOTE.z(),state("note_block"));
            doc=doc.withSection(doc.section(4).orElseThrow().withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),p));
            var tags=new LinkedHashMap<>(doc.tag().children());var item=new LinkedHashMap<>(StockItemData.toSavedPlay(raw).children());item.put("Slot",new ByteTag((byte)0));
            var be=new CompoundTag(Map.of("id",new StringTag("minecraft:campfire"),"x",new IntTag(FIRE.x()),"y",new IntTag(FIRE.y()),"z",new IntTag(FIRE.z()),"Items",new ListTag(10,List.of(new CompoundTag(item))),"CookingTimes",new IntArrayTag(new int[]{cook-1,0,0,0}),"CookingTotalTimes",new IntArrayTag(new int[]{cook,0,0,0})));
            tags.put("block_entities",new ListTag(10,List.of(be)));doc.withTag(new CompoundTag(tags)).writeTo(f,AnvilCompression.DEFLATE,1);
        }
    }
    private static void age(ItemEntityAnvil store,UUID id,int expected,int delay)throws IOException{
        var row=store.read(CENTER).entities().stream().filter(t->id.equals(LiveItemEntities.uuid(t.children().get("UUID")))).findFirst().orElseThrow();
        assert row.children().get("Age").equals(new ShortTag((short)expected)):row;
        assert row.children().get("PickupDelay").equals(new ShortTag((short)delay)):row;
    }
    public static void main(String[] args)throws Exception{
        String factsPath=System.getenv("CALCITE_TEST_FEATURE_FACTS"),bundle=System.getenv("CALCITE_TEST_SERVER_JAR"),registry=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(factsPath==null||bundle==null||registry==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS, CALCITE_TEST_SERVER_JAR, CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        var facts=StockFluidFacts.open(Path.of(factsPath));var recipes=StockStationRecipes.load(Path.of(bundle),PinnedVanillaRegistrySnapshot.load(Path.of(registry)));
        var raw=stack("cod");var recipe=Objects.requireNonNull(recipes.cooking(Heat.CAMPFIRE,raw));
        Path root=Files.createTempDirectory("late-block-entity-owner");UUID existingId,cookedId;
        try{
            seed(root,raw,recipe.time());var ticks=SavedChunkTicks.stockOwner();var pubs=new LiveBlockPublications();var trace=new ArrayList<String>();
            var spec=new TicketedStockWorld.Spec(DIM,StockLocalBlockCommandOwnerTest.settings(root),ticks,at->{throw new AssertionError("unexpected fresh generation "+at);},owner->{
                var hooks=new LiveSimulationHooks(owner,true,MovementShapeCatalog.builtin(),facts,ticks,name->REG.blockStates().decode(new StringTag(name)),f->f==1||f==2?f:0,1,2,false,true,false,new Random(42),new LiveFluidWorld.Effects(){public void destroyWithDrops(BlockPos at,int limit){throw new AssertionError();}public void event(BlockPos at,int type,int data){}public void sound(BlockPos at,String key){}public void blockChanged(BlockPos at){}},pubs.sink(DIM));hooks.bindStations(recipes);return hooks;
            },2,2,true,1,1,()->true,t->{});
            try(var save=SavedWorldStart.open(root);var owner=new TicketedStockWorld.MultiDimension(save,List.of(spec))){
                owner.bindItems(save,new AtomicInteger()::incrementAndGet);var level=owner.level(DIM);var hooks=owner.liveHooks(DIM).orElseThrow();var items=owner.liveItems(DIM).orElseThrow();
                level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));level.promoteWaitingBodies();level.settleBetweenTicks();assert level.entitiesTicking(CENTER);
                var existing=items.drop(null,stack("stone"),new Vec3(10.5,80,10.5),new Vec3(.2,0,0),20).orElseThrow();existingId=existing.uuid();
                owner.simulation(DIM).bindRandomTicks(()->1,new Random(42){@Override public int nextInt(int bound){if(bound==48){trace.add("weather");return 1;}return super.nextInt(bound);}});
                hooks.blocks().notes.feedback(pubs,DIM,()->{assert !trace.isEmpty()&&trace.stream().allMatch("weather"::equals):trace;assert items.views().size()==1&&items.views().getFirst().position().equals(existing.position());trace.add("event");return 123L;});
                hooks.blocks().notes.play(NOTE,state("note_block"));owner.tick();
                assert trace.getLast().equals("event"):trace;assert trace.stream().filter("event"::equals).count()==1;
                var moved=items.views().stream().filter(v->v.uuid().equals(existingId)).findFirst().orElseThrow();assert !moved.position().equals(existing.position());
                var cooked=items.views().stream().filter(v->v.stack().equals(recipe.result())).findFirst().orElseThrow();cookedId=cooked.uuid();assert items.views().size()==2;
                assert ((ListTag)hooks.world().blockEntity(FIRE).orElseThrow().children().get("Items")).elements().isEmpty();
                owner.checkpointEntities();var store=save.stockEntityStorage(DIM);age(store,existingId,1,19);age(store,cookedId,0,10);
                owner.tick();owner.checkpointEntities();age(store,existingId,2,18);age(store,cookedId,1,9);
            }
            var reopened=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));age(reopened,existingId,2,18);age(reopened,cookedId,1,9);
        }finally{try(var walk=Files.walk(root)){for(var f:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("Actual weather, note event, resident motion, late campfire drop and physical entity age/pickup reopen exact");
    }
}
