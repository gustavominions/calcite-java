package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

public final class StockLooseItemCommandTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static UUID id(int n){return new UUID(2026,n);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static Stack stack(String name,int count){return new Stack(StockItemData.id("minecraft:"+name),count,List.of());}
    private static CompoundTag item(int n,String kind)throws Exception{
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag("minecraft:item"));fields.put("UUID",LiveItemEntities.uuidTag(id(n)));
        fields.put("Pos",vector(8+n,80,8));fields.put("Motion",vector(0,0,0));
        fields.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        fields.put("NoGravity",new ByteTag((byte)1));fields.put("Age",new ShortTag((short)7));fields.put("PickupDelay",new ShortTag((short)20));
        fields.put("Health",new ShortTag((short)5));fields.put("Tags",new ListTag(8,List.of(new StringTag("loose"+n))));
        fields.put("Item",StockItemData.toSavedPlay(stack(kind,n)));
        return new CompoundTag(fields);
    }
    private static String key(List<byte[]> packets)throws Exception{
        eq(packets.size(),1);var n=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(n.children().get("translate")==null)n=(CompoundTag)((ListTag)n.children().get("extra")).elements().getFirst();
        return ((StringTag)n.children().get("translate")).value();
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-loose-item-command");var root=temp.resolve("world");
        var rows=List.of(item(1,"stone"),item(2,"bread"));
        try {
            StockWorldInitializer.createFlat(root,assets,42);
            var disk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities"));disk.initializeIfAbsent(CENTER,rows,0,()->{});
            try(var save=SavedWorldStart.open(root)){
                save.registry(registry);var board=StockScoreboardCommands.open(save);
                try(var owner=LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate()).open(save)){
                    owner.bindEntityIds(new StockEntityIds(),12345L);var level=owner.level(DIM);var holds=new ArrayList<AutoCloseable>();
                    try{
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)holds.add(level.holdSpawn(new ChunkPos(x,z)));
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
                        var items=owner.liveItems(DIM).orElseThrow();for(var at:TicketedStockWorld.publishedFullEntityCut(level))items.activate(at);
                        var source=StockLocalCommandInputTest.player(new Vec3(8,80,8),0,0);
                        var access=new PreparedCohortService.CommandAccess(){public boolean give(List<UUID> p,Stack s,int count){throw new AssertionError();}};
                        var tracker=new LiveItemTracker(1,64);
                        eq(tracker.refresh(items.views(),source.motion().position(),p->true).size(),4);
                        String a="@e[type=item,tag=loose1]",b="@e[type=item,tag=loose2]";
                        java.util.function.Function<String,List<byte[]>> run=command->{try{return StockLootRecipeCommands.execute(command,2,true,source,List.of(source),owner,access,board,true).orElseThrow();}catch(java.io.IOException e){throw new java.io.UncheckedIOException(e);}};
                        eq(key(run.apply("item replace entity "+a+" contents with diamond 3")),"commands.item.entity.replace.success.single.known_item");
                        eq(items.views().getFirst().stack(),stack("diamond",3));eq(items.views().getFirst().stackRevision(),1L);
                        eq(tracker.refresh(items.views(),source.motion().position(),p->true).size(),1);
                        eq(key(run.apply("item modify entity "+a+" contents {type:set_count,count:5}")),"commands.item.entity.modify.success.single");
                        eq(key(run.apply("item replace entity "+b+" contents from entity "+a+" contents")),"commands.item.entity.replace.success.single");
                        eq(items.views().stream().map(LiveItemEntities.View::stack).toList(),List.of(stack("diamond",5),stack("diamond",5)));
                        eq(key(run.apply("item replace entity "+a+" weapon.mainhand with stone")),"commands.item.target.no_such_slot");
                        eq(StockLootRecipeCommands.execute("item replace entity "+a+" contents with stone",1,true,source,List.of(source),owner,access,board,true),Optional.empty());
                        var rejected=StockLootRecipeCommands.execute("item replace entity "+a+" contents with stone",2,true,source,List.of(source),owner,access,board,false).orElseThrow();
                        eq(items.views().getFirst().stack(),stack("diamond",5));
                        // The physical snapshot is the actual entity owner rather than a shadow inventory.
                        owner.flushItemTransfers(DIM);
                        var physical=disk.read(CENTER).entities();eq(physical.size(),2);
                        for(var row:physical)eq(StockItemData.fromSavedPlay((CompoundTag)row.children().get("Item")).stack(),stack("diamond",5));
                        eq(key(run.apply("item replace entity "+b+" contents with air")),"commands.item.entity.replace.success.single.known_item");
                        eq(items.views().getLast().stack(),null);
                        items.tick(List.of(CENTER),0,1);
                        eq(items.views().size(),1);eq(items.views().getFirst().uuid(),id(1));
                        owner.flushItemTransfers(DIM);
                        eq(disk.read(CENTER).entities().size(),1);
                    }finally{for(var h:holds)h.close();}
                }
            }
            eq(disk.read(CENTER).entities().size(),1);
            for(var row:disk.read(CENTER).entities())eq(StockItemData.fromSavedPlay((CompoundTag)row.children().get("Item")).stack(),stack("diamond",5));
            System.out.println("native loose item contents owner: two physical UUIDs, tracked metadata, command source copy and modifier, guarded selection and cold Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
