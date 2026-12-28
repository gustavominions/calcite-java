package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.game.AuthoritativeMovement;
import calcite.game.PlayerInventory;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;

/** Native player loot give/add and entityReplace on the actual player
 * inventory owner, with recipient isolation, native accepted drop index,
 * guarded equipment/grid/cursor and physical player saves. */
public final class StockPlayerLootOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Stack item(String name,int count){return new Stack(StockItemData.id("minecraft:"+name),count,List.of());}
    private static String table(String name,int count){return "{pools:[{rolls:1,entries:[{type:item,name:"+name+",modifier:{type:set_count,count:"+count+"}}]}]}";}
    private static String pair(String a,String b){return "{pools:[{rolls:1,entries:[{type:item,name:"+a+"}]},{rolls:1,entries:[{type:item,name:"+b+"}]}]}";}
    private static CompoundTag message(List<byte[]> packets)throws Exception{
        eq(packets.size(),1);var n=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(n.children().get("translate")==null)n=(CompoundTag)((ListTag)n.children().get("extra")).elements().getFirst();return n;
    }
    private static String key(List<byte[]> packets)throws Exception{return ((StringTag)message(packets).children().get("translate")).value();}
    private static PreparedCohortService.Player player(int id,String name){
        var p=StockLocalCommandInputTest.player(new Vec3(id+.5,80,8.5),0,0);
        return new PreparedCohortService.Player(new UUID(0,id),name,id,DIM,p.motion()).withSelectorOrder(id,id);
    }
    private static final class Owners implements PreparedCohortService.CommandAccess {
        final List<PreparedCohortService.Player> roster=List.of(player(1,"Steve"),player(2,"Alex"),player(3,"Pat"));
        final Map<UUID,StockPlayInventoryOwner> map=new LinkedHashMap<>();
        final Map<UUID,List<byte[]>> packets=new LinkedHashMap<>();
        Owners(StockCraftingRecipes recipes)throws Exception{
            for(var p:roster){
                var stock=new StockPlayInventoryOwner(null,0,()->true,recipes);
                stock.withMode(()->p.name().equals("Alex")?AuthoritativeMovement.Mode.CREATIVE:
                        p.name().equals("Pat")?AuthoritativeMovement.Mode.SPECTATOR:AuthoritativeMovement.Mode.SURVIVAL);
                stock.ingress().attach();stock.broadcastCommandInventory(ignored->{});
                map.put(p.id(),stock);packets.put(p.id(),new ArrayList<>());
            }
        }
        StockPlayInventoryOwner stock(int i){return map.get(roster.get(i).id());}
        public boolean give(List<UUID> who,Stack item,int count){throw new AssertionError("not ordinary give");}
        @Override public int insertLoot(List<UUID> targets,Stack stack)throws java.io.IOException{
            int n=0;for(var id:new LinkedHashSet<>(targets)){var owner=map.get(id);if(owner!=null&&owner.insertLootStack(stack,packets.get(id)::add))n++;}return n;
        }
        @Override public PreparedCohortService.LootPlacement replaceLootReceipt(List<UUID> targets,int slot,int count,List<Stack> drops)throws java.io.IOException{
            int n=0,last=-1;for(var id:new LinkedHashSet<>(targets)){
                var owner=map.get(id);if(owner==null)continue;
                var cut=owner.replaceLootSlots(slot,count,drops,packets.get(id)::add);n+=cut.hits();if(cut.hits()>0)last=cut.lastDrop();
            }return new PreparedCohortService.LootPlacement(n,last);
        }
        void clearPackets(){packets.values().forEach(List::clear);}
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var recipes=StockCraftingRecipes.load(assets.resolve("server-26.4.1.jar"),registry);var owners=new Owners(recipes);
        var steve=owners.stock(0);var alex=owners.stock(1);var pat=owners.stock(2);
        var s=steve.inventory();var a=alex.inventory();var p=pat.inventory();
        // Native preferred order: held then matching offhand then physical.
        s.setSlot(0,0,item("stone",63));s.setSlot(1,0,item("stone",63));s.setWorn(PlayerInventory.Equipment.OFFHAND,item("stone",62));
        eq(steve.insertLootStack(item("stone",5),owners.packets.get(owners.roster.getFirst().id())::add),true);
        eq(s.slot(0,0),item("stone",64));eq(s.worn(PlayerInventory.Equipment.OFFHAND),item("stone",64));
        eq(s.slot(1,0),item("stone",64));eq(s.slot(2,0),item("stone",1));
        // Native damage path puts the whole resolved stack into a free
        // slot, without merging into an otherwise equal damaged stack.
        var damage=List.of(new Change(Component.DAMAGE,new NumberValue(1)),new Change(Component.MAX_STACK_SIZE,new NumberValue(2)));
        var damaged=new Stack(StockItemData.id("minecraft:iron_pickaxe"),1,damage);
        var pair=new Stack(damaged.item(),2,damage);s.setSlot(3,0,damaged);
        eq(steve.insertLootStack(pair,ignored->{}),true);eq(s.slot(3,0),damaged);eq(s.slot(4,0),pair);
        // Saved raw patch identity, not a default-equivalent effective stack.
        var explicit=new Stack(StockItemData.id("minecraft:stone"),1,List.of(new Change(Component.MAX_STACK_SIZE,new NumberValue(64))));
        if(!StockLootRecipeCommands.sameLootComponents(item("stone",1),explicit)){
            s.setSlot(5,0,item("stone",1));eq(steve.insertLootStack(explicit,ignored->{}),true);
            eq(s.slot(5,0),item("stone",1));eq(s.slot(6,0),explicit);
        }
        // Survival consumes a partial insertion but returns false; creative
        // consumes the same remainder even if no slot has space.
        for(int i=0;i<36;i++){s.setSlot(i,0,item("dirt",64));a.setSlot(i,0,item("dirt",64));}
        s.setWorn(PlayerInventory.Equipment.OFFHAND,item("dirt",64));a.setWorn(PlayerInventory.Equipment.OFFHAND,item("dirt",64));
        s.setSlot(0,0,item("diamond",63));a.setSlot(0,0,item("diamond",63));
        eq(steve.insertLootStack(item("diamond",3),ignored->{}),false);eq(s.slot(0,0),item("diamond",64));
        eq(alex.insertLootStack(item("diamond",3),ignored->{}),true);eq(a.slot(0,0),item("diamond",64));
        eq(alex.insertLootStack(item("emerald",2),ignored->{}),true);eq(steve.insertLootStack(item("emerald",2),ignored->{}),false);
        // Existing slot ownership, armor acceptance and unavailable sound
        // hook remain fenced. Head may accept arbitrary item.
        eq(steve.replaceLootSlots(100,1,List.of(item("stone",1)),ignored->{}).hits(),0);
        var boots=item("iron_boots",1);
        var equip=ScalarItemStacks.builtin().effective(boots,Component.EQUIPPABLE);
        if(!(equip instanceof StockItemEquipmentData.Equippable e)||e.equipSound()==null)throw new AssertionError("stock boots sound fixture");
        eq(steve.replaceLootSlots(100,1,List.of(boots),ignored->{}).hits(),0);
        eq(pat.replaceLootSlots(100,1,List.of(boots),ignored->{}).hits(),1);eq(p.worn(PlayerInventory.Equipment.FEET),boots);
        eq(steve.replaceLootSlots(103,1,List.of(item("stone",1)),ignored->{}).hits(),1);
        eq(steve.replaceLootSlots(200,1,List.of(item("diamond",1)),ignored->{}).hits(),0);
        eq(steve.replaceLootSlots(105,1,List.of(item("diamond",1)),ignored->{}).hits(),0);
        eq(steve.replaceLootSlots(499,1,List.of(item("gold_ingot",2)),ignored->{}).hits(),1);
        eq(steve.readCommandCopy(499).orElseThrow().stack(),item("gold_ingot",2));
        var grid=new ArrayList<byte[]>();eq(steve.replaceLootSlots(500,2,List.of(item("stone",1)),grid::add).hits(),2);
        eq(s.menuSlot(1),item("stone",1));eq(s.menuSlot(2),null);
        if(grid.size()<4)throw new AssertionError("missing personal grid result receipts "+grid.size());
        // Clear cursor/grid through the same actual owner before physical save.
        eq(steve.replaceLootSlots(499,1,List.of(),ignored->{}).lastDrop(),0);
        eq(steve.replaceLootSlots(500,1,List.of(),ignored->{}).hits(),1);
        var temp=Files.createTempDirectory("stock-player-loot-owner");var root=temp.resolve("world");
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            try(var save=SavedWorldStart.open(root)){
                save.registry(registry);var storage=new StockDataCommands(root);storage.bind(save);
                try(var world=LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate()).open(save)){
                    world.bindEntityIds(new StockEntityIds(),12345L);
                    var source=owners.roster.getFirst();owners.clearPackets();
                    // Steve refuses all and Alex accepts discarded remainder
                    // even though both have full inventories. Pat has empty
                    // inventory and receives the actual drop.
                    var give=StockLootRecipeCommands.execute("loot give @a loot "+table("emerald",2),2,true,source,owners.roster,world,owners).orElseThrow();
                    eq(key(give),"commands.drop.success.multiple");eq(p.slot(0,0),item("emerald",2));
                    eq(owners.packets.get(source.id()),List.of());
                    // First drop to chest armor fails, second to head takes
                    // diamond. The native single success names *diamond*.
                    var one=StockLootRecipeCommands.execute("loot replace entity Steve armor.chest 2 loot "+pair("stone","diamond"),
                            2,true,source,owners.roster,world,owners).orElseThrow();
                    eq(key(one),"commands.drop.success.single");eq(s.worn(PlayerInventory.Equipment.HEAD),item("diamond",1));
                    var with=(ListTag)message(one).children().get("with");
                    var shown=(CompoundTag)with.elements().get(1);
                    eq(((CompoundTag)shown.children().get("hover_event")).children().get("id"),new StringTag("minecraft:diamond"));
                    // Cursor and personal grid are native slot names through
                    // the same actual inventory owner; ender remains refused.
                    eq(key(StockLootRecipeCommands.execute("loot replace entity Steve player.cursor loot "+table("iron_ingot",2),2,true,source,owners.roster,world,owners).orElseThrow()),"commands.drop.success.single");
                    eq(steve.readCommandCopy(499).orElseThrow().stack(),item("iron_ingot",2));
                    eq(key(StockLootRecipeCommands.execute("loot replace entity Steve enderchest.0 loot "+table("iron_ingot",1),2,true,source,owners.roster,world,owners).orElseThrow()),"commands.drop.success.multiple");
                    eq(StockLootRecipeCommands.execute("loot give @a loot "+table("diamond",1),1,true,source,owners.roster,world,owners),Optional.empty());
                    StockExecuteCommand.Dispatcher no=(command,who,online)->{throw new AssertionError("unowned loot dispatcher");};
                    eq(StockExecuteCommand.execute("execute store result storage fixture:players replaced int 1 run loot replace entity @a hotbar.0 2 loot "+table("gold_ingot",1),2,false,source,owners.roster,world,owners,storage,null,no).orElseThrow(),List.of());
                    eq(storage.getOutcome("data get storage fixture:players replaced",2,false).orElseThrow().result(),6);
                    for(var stock:List.of(steve,alex,pat)){eq(stock.inventory().slot(0,0),item("gold_ingot",1));eq(stock.inventory().slot(1,0),null);}
                    eq(StockExecuteCommand.execute("execute store result storage fixture:players given int 1 run loot give @a loot "+table("diamond",2),2,false,source,owners.roster,world,owners,storage,null,no).orElseThrow(),List.of());
                    eq(storage.getOutcome("data get storage fixture:players given",2,false).orElseThrow().result(),3);
                    eq(steve.replaceLootSlots(499,1,List.of(),ignored->{}).hits(),1);
                    var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
                    for(var member:owners.roster){
                        var pose=PlayerSaveFiles.withPose(new CompoundTag(Map.of()),DIM,new SavedPlayerPosition.Position(2,80,8),new SavedPlayerPosition.Rotation(0,0));
                        var stock=owners.map.get(member.id());
                        files.save(member.id(),files.stockInventory().write(pose,stock.inventory(),0));
                    }
                }
            }
            var files=PlayerSaveFiles.readOnly(root.resolve("players/data"));
            for(var member:owners.roster){
                var loaded=files.load(member.id()).orElseThrow().data();var cold=files.stockInventory().restore(loaded);
                var actual=owners.map.get(member.id()).inventory();
                for(int i=0;i<36;i++)eq(cold.slot(i,0),actual.slot(i,0));
                for(var equipment:PlayerInventory.Equipment.values())eq(cold.worn(equipment),actual.worn(equipment));
            }
            try(var save=SavedWorldStart.open(root)){
                save.registry(registry);var storage=new StockDataCommands(root);storage.bind(save);
                eq(storage.getOutcome("data get storage fixture:players replaced",2,false).orElseThrow().result(),6);
                eq(storage.getOutcome("data get storage fixture:players given",2,false).orElseThrow().result(),3);
            }
        }finally{try(var paths=Files.walk(temp)){for(var file:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
    }
}
